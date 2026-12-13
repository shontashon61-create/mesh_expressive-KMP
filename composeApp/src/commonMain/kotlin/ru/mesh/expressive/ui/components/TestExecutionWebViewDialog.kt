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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
        SideEffect { controller.onCloseRequested = { viewModel.closeTestExecution() } }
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
                        systemPrompt = "Ты помогаешь ученику решить задания ЦДЗ. Дай чёткие, структурированные ответы по номерам заданий, чтобы их можно было сразу отметить на странице.",
                    ) { delta ->
                        aiResponseText += delta
                    }
                    if (result.isFailure) {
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

        Dialog(
            onDismissRequest = { viewModel.closeTestExecution() },
            properties = DialogProperties(usePlatformDefaultWidth = false)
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
                                        onClick = { controller.extractAiTasksForSolve() }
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
                            onDismiss = {
                                aiJob?.cancel()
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
                    SelectionContainer {
                        Text(
                            text = responseText.ifBlank {
                                if (streaming) "ИИ анализирует задания..." else "Ответ пока пуст"
                            },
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Закрыть")
                    }
                    Button(
                        onClick = onCopyResponse,
                        enabled = responseText.isNotBlank(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Скопировать")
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
