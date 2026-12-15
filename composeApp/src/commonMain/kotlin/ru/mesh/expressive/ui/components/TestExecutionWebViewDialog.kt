package ru.mesh.expressive.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.ui.tooling.preview.Preview
import ru.mesh.expressive.data.ai.AiEndpointStore
import ru.mesh.expressive.data.repository.AiRepository
import ru.mesh.expressive.ui.theme.ExpressiveBottomSheetShape
import ru.mesh.expressive.ui.theme.LocalIsDarkTheme
import ru.mesh.expressive.ui.viewmodel.MeshMainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TestExecutionWebViewDialog(viewModel: MeshMainViewModel) {
    val activeUrl by viewModel.activeTestExecutionUrl.collectAsState()
    val activeTitle by viewModel.activeTestExecutionTitle.collectAsState()
    val profile by viewModel.studentProfile.collectAsState()
    val uriHandler = LocalUriHandler.current
    val clipboardManager = LocalClipboardManager.current
    val showToast = rememberPlatformToast()
    val isAppDark = LocalIsDarkTheme.current

    if (activeUrl != null) {
        val targetUrl = activeUrl!!
        var progress by remember { mutableIntStateOf(0) }
        var isPageLoading by remember { mutableStateOf(true) }
        var isCdzDarkTheme by remember(targetUrl, isAppDark) { mutableStateOf(isAppDark) }
        var loadErrorText by remember(targetUrl) { mutableStateOf<String?>(null) }
        val controller = rememberPlatformTestWebViewController()
        val coroutineScope = rememberCoroutineScope()

        val aiEndpoint = remember(targetUrl) { AiEndpointStore(viewModel.sessionManager).activeReadyEndpoint() }
        val aiRepository = remember { AiRepository() }
        var aiSheetVisible by remember { mutableStateOf(false) }
        var aiStreaming by remember { mutableStateOf(false) }
        var aiResponseText by remember { mutableStateOf("") }
        var aiErrorText by remember { mutableStateOf<String?>(null) }
        var aiJob by remember { mutableStateOf<Job?>(null) }

        fun startWebViewAiSolve(extractedPrompt: String) {
            val endpoint = aiEndpoint ?: return
            aiJob?.cancel()
            aiSheetVisible = true
            aiStreaming = true
            aiResponseText = ""
            aiErrorText = null
            aiJob = coroutineScope.launch {
                try {
                    val result = aiRepository.completeStreaming(
                        endpoint = endpoint,
                        userPrompt = extractedPrompt,
                        systemPrompt = "Ты помогаешь ученику решить задания ЦДЗ. Дай чёткие, структурированные ответы по номерам заданий, чтобы их можно было сразу отметить на странице. Пиши обычным читаемым текстом без Markdown-разметки (не используй #, **, __, ``` и символы $).",
                    ) { delta ->
                        aiResponseText += delta
                    }
                    if (result.isFailure) {
                        aiResponseText = ""
                        aiErrorText = result.exceptionOrNull()?.message ?: "Ошибка запроса к ИИ"
                    } else {
                        aiResponseText = result.getOrThrow()
                    }
                } catch (c: CancellationException) {
                    throw c
                } catch (e: Exception) {
                    aiErrorText = e.message ?: "Ошибка запроса к ИИ"
                } finally {
                    aiStreaming = false
                }
            }
        }

        val token = viewModel.sessionManager.authToken?.replace("Bearer ", "")?.trim() ?: ""
        val contingentGuid = profile.contingentGuid.trim()
        val activeRegion = viewModel.sessionManager.getActiveRegion()
        val epguSession = viewModel.sessionManager.epguSessionId?.trim().orEmpty()
        val epguToken = viewModel.sessionManager.epguAccessToken?.trim().orEmpty()
        val epguUser = viewModel.sessionManager.epguUserId?.trim().orEmpty()

        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            PlatformBackHandler {
                viewModel.closeTestExecution()
            }
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                text = activeTitle ?: "Выполнение задания",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        navigationIcon = {
                            ExpressiveIconButton(
                                tooltipText = "Закрыть",
                                onClick = { viewModel.closeTestExecution() }
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Закрыть")
                            }
                        },
                        actions = {
                            if (controller.supportsAiExtraction) {
                                ExpressiveIconButton(
                                    tooltipText = if (isCdzDarkTheme) "Светлая тема ЦДЗ" else "Тёмная тема ЦДЗ",
                                    onClick = { isCdzDarkTheme = !isCdzDarkTheme }
                                ) {
                                    Icon(
                                        imageVector = if (isCdzDarkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                        contentDescription = if (isCdzDarkTheme) "Светлая тема ЦДЗ" else "Тёмная тема ЦДЗ"
                                    )
                                }
                                if (aiEndpoint != null) {
                                    ExpressiveIconButton(
                                        tooltipText = "Решить с ИИ",
                                        onClick = {
                                            if ((aiResponseText.isNotBlank() || aiErrorText != null) && !aiStreaming) {
                                                aiSheetVisible = true
                                                return@ExpressiveIconButton
                                            }
                                            controller.extractAiTasksForSolve()
                                        }
                                    ) {
                                        Icon(Icons.Rounded.Bolt, contentDescription = "Решить с ИИ")
                                    }
                                }
                                ExpressiveIconButton(
                                    tooltipText = "Копировать задания для ИИ",
                                    onClick = { controller.extractAiTasks() }
                                ) {
                                    AiCopyTasksIcon()
                                }
                            }
                            ExpressiveIconButton(
                                tooltipText = "Обновить",
                                onClick = {
                                    if (!viewModel.refreshTestExecution()) {
                                        controller.reload()
                                    }
                                }
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Обновить")
                            }
                            ExpressiveIconButton(
                                tooltipText = "В браузере",
                                onClick = { runCatching { uriHandler.openUri(targetUrl) } }
                            ) {
                                Icon(Icons.Rounded.OpenInBrowser, contentDescription = "В браузере")
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                }
            ) { paddingValues ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                    PlatformTestWebView(
                        url = targetUrl,
                        title = activeTitle.orEmpty(),
                        authToken = token,
                        contingentGuid = contingentGuid,
                        isCollege = activeRegion.isCollege,
                        apiSchoolUrl = activeRegion.apiSchoolUrl,
                        apiBaseUrl = activeRegion.apiBaseUrl,
                        isGosuslugiProvider = activeRegion.isGosuslugiProvider,
                        epguSessionId = epguSession,
                        epguAccessToken = epguToken,
                        epguUserId = epguUser,
                        isDarkTheme = isCdzDarkTheme,
                        controller = controller,
                        onProgressChanged = { progress = it },
                        onLoadingChanged = { isPageLoading = it },
                        onErrorChanged = { loadErrorText = it },
                        onAiPromptExtracted = { promptText -> startWebViewAiSolve(promptText) },
                        modifier = Modifier.fillMaxSize()
                    )

                    if (isPageLoading && progress in 0..99) {
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter)
                                .height(3.dp),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    if (!loadErrorText.isNullOrBlank()) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(16.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Text(
                                text = loadErrorText!!,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                            )
                        }
                    }

                    if (aiSheetVisible) {
                        WebViewAiSolveBottomSheet(
                            modelName = aiEndpoint?.model.orEmpty(),
                            streaming = aiStreaming,
                            responseText = aiResponseText,
                            errorText = aiErrorText,
                            onCopyResponse = {
                                clipboardManager.setText(AnnotatedString(aiResponseText))
                                showToast("Ответ ИИ скопирован")
                            },
                            onRetry = {
                                controller.extractAiTasksForSolve()
                            },
                            onDismiss = {
                                aiJob?.cancel()
                                if (aiStreaming) aiResponseText = ""
                                aiStreaming = false
                                aiSheetVisible = false
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WebViewAiSolveBottomSheet(
    modelName: String,
    streaming: Boolean,
    responseText: String,
    errorText: String?,
    onCopyResponse: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    PlatformBackHandler(onBack = onDismiss)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.52f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 540.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            shape = ExpressiveBottomSheetShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 1f),
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 32.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "ИИ-помощник",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (modelName.isNotBlank()) {
                            Text(
                                text = modelName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (streaming) {
                        M3CircularWavyLoader(
                            size = 20.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (errorText != null) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 1f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errorText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 1f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 120.dp, max = 300.dp)
                ) {
                    val scroll = rememberScrollState()
                    val formattedResponse = remember(responseText, streaming) {
                        if (responseText.isBlank()) {
                            AnnotatedString(if (streaming) "ИИ анализирует задания..." else "Ответ пока пуст")
                        } else {
                            formatAiResponseText(responseText)
                        }
                    }
                    SelectionContainer {
                        Text(
                            text = formattedResponse,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .verticalScroll(scroll)
                                .padding(14.dp)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Закрыть")
                    }
                    OutlinedButton(
                        onClick = onRetry,
                        enabled = !streaming,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Повторить")
                    }
                    Button(
                        onClick = onCopyResponse,
                        enabled = !streaming && errorText == null && responseText.isNotBlank(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Копировать")
                    }
                }
            }
        }
    }
}

@Composable
fun AiCopyTasksIcon(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(26.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.SmartToy,
            contentDescription = "Копировать задания в JSON для ИИ",
            modifier = Modifier
                .size(21.dp)
                .align(Alignment.TopStart)
        )
        Box(
            modifier = Modifier
                .size(13.dp)
                .align(Alignment.BottomEnd)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = null,
                modifier = Modifier.size(9.dp)
            )
        }
    }
}

@Preview
@Composable
fun AiCopyTasksIconPreview() {
    MaterialTheme {
        Surface(modifier = Modifier.padding(16.dp)) {
            AiCopyTasksIcon()
        }
    }
}

private fun formatAiResponseText(raw: String): AnnotatedString {
    val cleaned = raw
        .replace(Regex("```[a-zA-Z0-9_-]*\\r?\\n?"), "")
        .replace("```", "")
        .replace(Regex("\\$\\$([^$]+)\\$\\$")) { it.groupValues[1].trim() }
        .replace(Regex("(?<!\\\\)\\$([^$\\n]+)\\$")) { it.groupValues[1].trim() }
        .trim()

    val lines = cleaned.lines()
    return buildAnnotatedString {
        lines.forEachIndexed { lineIdx, rawLine ->
            val trimmedStart = rawLine.trimStart()
            val headingMatch = Regex("^(#{1,6})\\s+(.+)$").find(trimmedStart)
            if (headingMatch != null) {
                val headingText = headingMatch.groupValues[2].trim()
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                appendInlineMarkdown(headingText)
                pop()
            } else {
                val normalizedLine = when {
                    trimmedStart.startsWith("- ") || trimmedStart.startsWith("* ") -> {
                        val indent = rawLine.length - trimmedStart.length
                        " ".repeat(indent) + "• " + trimmedStart.drop(2)
                    }
                    else -> rawLine
                }
                appendInlineMarkdown(normalizedLine)
            }
            if (lineIdx < lines.lastIndex) {
                append('\n')
            }
        }
    }
}

private val INLINE_MD_TOKEN_REGEX = Regex("(\\*\\*[^*\\n]+\\*\\*|__[^_\\n]+__|`[^`\\n]+`|\\*[^*\\n]+\\*)")

private fun AnnotatedString.Builder.appendInlineMarkdown(text: String) {
    var cursor = 0
    for (match in INLINE_MD_TOKEN_REGEX.findAll(text)) {
        if (match.range.first > cursor) {
            append(text.substring(cursor, match.range.first))
        }
        val token = match.value
        when {
            token.startsWith("**") && token.endsWith("**") && token.length > 4 -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(token.substring(2, token.length - 2))
                pop()
            }
            token.startsWith("__") && token.endsWith("__") && token.length > 4 -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(token.substring(2, token.length - 2))
                pop()
            }
            token.startsWith("`") && token.endsWith("`") && token.length > 2 -> {
                pushStyle(SpanStyle(fontFamily = FontFamily.Monospace))
                append(token.substring(1, token.length - 1))
                pop()
            }
            token.startsWith("*") && token.endsWith("*") && token.length > 2 -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(token.substring(1, token.length - 1))
                pop()
            }
            else -> append(token)
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        append(text.substring(cursor))
    }
}
