package ru.mesh.expressive.feature.cdz

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ru.mesh.expressive.data.repository.AiRepository
import ru.mesh.expressive.ui.theme.ExpressiveCardShape
import ru.mesh.expressive.ui.theme.ExpressiveHeroShape
import ru.mesh.expressive.ui.theme.PillShape

private const val CDZ_INSTRUCTION = "Объясни принцип решения, не давая готовый ответ."
private const val CDZ_TEXT_LIMIT = 3000

// Показываем только проверенный HTTPS-хост. Не используем имя из настроек или полный URL.
internal fun cdzRecipient(url: String?): String? {
    if (url == null || !url.startsWith("https://", ignoreCase = true)) return null
    val match = Regex("""([A-Za-z0-9.-]+)(?::([0-9]{1,5}))?(?:/[A-Za-z0-9_./~-]*)?""")
        .matchEntire(url.drop(8)) ?: return null
    val host = match.groupValues[1].lowercase()
    val port = match.groupValues[2]
    if (port.isNotEmpty() && port.toInt() !in 1..65535) return null
    val parts = host.split('.')
    if (host.length > 253 || parts.size < 2 || parts.last().all(Char::isDigit)) return null
    if (parts.any { it.length !in 1..63 || it.startsWith('-') || it.endsWith('-') }) return null
    if (parts.last() in setOf("example", "invalid", "localhost", "test", "local") ||
        parts.any { it in setOf("placeholder", "example", "localhost") }
    ) return null
    return host
}

private fun String.hasHiddenChars(): Boolean = any {
    it.category == CharCategory.FORMAT || (it.isISOControl() && it !in "\n\t\r")
}

// Только обычные текстовые блоки открытого условия, без медиа, ответов и метаданных.
// Для неподдерживаемого формата пользователь сам вводит вопрос в пустое поле.
internal fun cdzQuestionPreview(blocks: JsonArray): String {
    val pieces = mutableListOf<String>()
    var size = 0
    for (element in blocks) {
        val block = element as? JsonObject ?: continue
        val type = (block["type"] as? JsonPrimitive)?.content ?: continue
        if (type != "content/text" || "atomic_type" in block) continue
        val text = (block["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: continue
        if (text.isEmpty()) continue
        if (text.length > CDZ_TEXT_LIMIT || text.hasHiddenChars() ||
            text.any { it in "<>@{}" } || "://" in text || "www." in text.lowercase()
        ) return ""
        size += text.length + if (pieces.isEmpty()) 0 else 1
        if (size > CDZ_TEXT_LIMIT) return ""
        pieces += text
    }
    return pieces.joinToString("\n")
}

internal fun cdzReviewedQuestion(
    text: String,
    recipient: String?,
    currentUrl: String?,
    unchanged: Boolean,
): String? {
    if (!unchanged || recipient == null || recipient != cdzRecipient(currentUrl)) return null
    return text.takeIf { it.isNotBlank() && it.length <= CDZ_TEXT_LIMIT && !it.hasHiddenChars() }
}

internal suspend fun cdzRequestHint(request: suspend () -> Result<String>): String? = try {
    request().getOrThrow().takeIf { it.isNotBlank() }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

@Composable
internal fun CdzAiAssistantSheet(
    task: CdzTask,
    viewModel: CdzSolveViewModel,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val attemptId = remember { viewModel.attemptId }
    val endpoint = remember { viewModel.aiEndpoints.activeReadyEndpoint() }
    val recipient = remember(endpoint) { cdzRecipient(endpoint?.baseUrl) }
    var question by remember { mutableStateOf(cdzQuestionPreview(task.question)) }
    var sending by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val validText = question.isNotBlank() && !question.hasHiddenChars()

    fun sendReviewedQuestion() {
        if (sending || endpoint == null || recipient == null) return
        val current = viewModel.aiEndpoints.activeReadyEndpoint()
        val reviewed = cdzReviewedQuestion(
            text = question,
            recipient = recipient,
            currentUrl = current?.baseUrl,
            unchanged = endpoint == current && viewModel.phase == CdzPhase.Game &&
                viewModel.currentTask == task && attemptId > 0L && attemptId == viewModel.attemptId &&
                task.id > 0L && !viewModel.busy && viewModel.result == null,
        )
        if (reviewed == null) {
            notice = "Запрос не отправлен. Откройте вопрос заново и проверьте получателя."
            return
        }
        sending = true
        notice = null
        scope.launch {
            try {
                hint = cdzRequestHint {
                    AiRepository().complete(endpoint, userPrompt = reviewed, systemPrompt = CDZ_INSTRUCTION)
                }
                if (hint == null) notice = "Не удалось получить подсказку. Проверьте подключение и настройки ИИ."
            } finally {
                sending = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = ExpressiveHeroShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(if (hint == null) "Вопрос для ИИ" else "Подсказка ИИ") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = ExpressiveCardShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = recipient ?: "Нет доступного HTTPS-сервиса",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = when {
                                recipient == null -> "Можно скопировать вопрос или выбрать сервис в настройках ИИ."
                                hint != null -> "Подсказка не записана в ЦДЗ. Введите свой ответ в задании и нажмите «Сохранить ответ»."
                                else -> "Внешний сервис получит текст вопроса и инструкцию: «$CDZ_INSTRUCTION»"
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                val answer = hint
                if (answer != null) {
                    SelectionContainer { Text(answer) }
                } else {
                    OutlinedTextField(
                        value = question,
                        onValueChange = {
                            if (it.length <= CDZ_TEXT_LIMIT) {
                                question = it
                                notice = null
                            } else {
                                notice = "Сократите вопрос до $CDZ_TEXT_LIMIT знаков."
                            }
                        },
                        readOnly = sending,
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 7,
                        isError = question.hasHiddenChars(),
                        label = { Text("Ваш вопрос") },
                        placeholder = { Text("Что нужно объяснить?") },
                        supportingText = {
                            Text(
                                if (question.hasHiddenChars()) "Удалите невидимые символы."
                                else "Проверьте текст и уберите личные данные. Вложения не добавляются."
                            )
                        },
                    )
                    TextButton(
                        enabled = validText && !sending,
                        onClick = {
                            clipboard.setText(AnnotatedString(question))
                            notice = "Текст вопроса скопирован."
                        },
                    ) { Text("Скопировать вопрос") }
                }
                notice?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = {
            if (recipient != null && hint == null) {
                Button(
                    enabled = validText && !sending && !viewModel.busy,
                    shape = PillShape,
                    onClick = ::sendReviewedQuestion,
                ) { Text(if (sending) "Ждём ответ…" else "Отправить в ИИ") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        },
    )
}
