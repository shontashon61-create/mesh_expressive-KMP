package ru.mesh.expressive.ui.screens

import ru.mesh.expressive.ui.components.ExpressiveIconButton

import ru.mesh.expressive.ui.components.PlatformBackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import coil3.compose.LocalPlatformContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import ru.mesh.expressive.data.model.RewardItem
import ru.mesh.expressive.ui.components.M3CircularWavyLoader
import ru.mesh.expressive.ui.theme.*
import ru.mesh.expressive.ui.viewmodel.MeshMainViewModel

private enum class GiftFilterCategory(val label: String) {
    ALL("Все"),
    BUDGET("До 50"),
    MEDIUM("100-200"),
    PREMIUM("250+")
}

data class RecipientOption(
    val id: String,
    val name: String,
    val subtitle: String,
    val isBirthday: Boolean = false
)

enum class RecipientSelectionMode {
    CLASSMATES,
    SCHOOL,
    MANUAL
}

// Resolve the label and the outgoing ID together. Never reuse a label from another tab.
private val demoGiftRecipient = Regex("DEMO[0-9]+")

internal fun List<RecipientOption>.availableGiftRecipients(): List<RecipientOption> =
    map { it.copy(id = it.id.trim().uppercase(), name = it.name.trim()) }
        .filter {
            it.id.isNotBlank() && it.name.isNotBlank() &&
                it.id != "SELF" && it.id != "MY_SELF" && !demoGiftRecipient.matches(it.id)
        }
        .distinctBy { it.id }

internal fun resolveGiftRecipient(
    mode: RecipientSelectionMode,
    selectedId: String,
    manualId: String,
    classmates: List<RecipientOption>,
    school: List<RecipientOption>,
    self: RecipientOption
): RecipientOption? {
    val id = (if (mode == RecipientSelectionMode.MANUAL) manualId else selectedId).trim().uppercase()
    if (id.isBlank() || demoGiftRecipient.matches(id)) return null
    if (id == "SELF" || id == "MY_SELF") {
        return self.takeIf { mode != RecipientSelectionMode.MANUAL && !demoGiftRecipient.matches(it.id) }
    }
    if (id == self.id) return self
    return when (mode) {
        RecipientSelectionMode.CLASSMATES -> classmates.singleOrNull { it.id == id }
        RecipientSelectionMode.SCHOOL -> school.singleOrNull { it.id == id }
        RecipientSelectionMode.MANUAL -> classmates.singleOrNull { it.id == id }
            ?: school.singleOrNull { it.id == id }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GiftSendScreen(
    viewModel: MeshMainViewModel
) {
    PlatformBackHandler { viewModel.closeGiftSend() }

    val haptic = LocalHapticFeedback.current
    val context = LocalPlatformContext.current

    val rewards by viewModel.rewards.collectAsState()
    val gamification by viewModel.gamificationProfile.collectAsState()
    val starLeaders by viewModel.starLeaders.collectAsState()
    val classmates by viewModel.classmates.collectAsState()
    val studentProfile by viewModel.studentProfile.collectAsState()
    val schoolClasses by viewModel.schoolClasses.collectAsState()
    val selectedSchoolClassUid by viewModel.selectedSchoolClassUid.collectAsState()
    val schoolClassStudents by viewModel.schoolClassStudents.collectAsState()
    val isSchoolStudentsLoading by viewModel.isSchoolStudentsLoading.collectAsState()

    val selfRecipient = RecipientOption(
        id = gamification.gamificationId.orEmpty().trim().uppercase().ifBlank { "SELF" },
        name = "Себе (${studentProfile.firstName.ifBlank { "Мой профиль" }})",
        subtitle = ""
    )

    val initialGift by viewModel.selectedGiftForSend.collectAsState()
    val initialRecipientId by viewModel.targetRecipientGamifId.collectAsState()

    var selectedGiftId by remember(initialGift, rewards) {
        mutableStateOf(initialGift?.id ?: rewards.firstOrNull()?.id ?: "306")
    }
    var isChangingGift by remember(initialGift) {
        mutableStateOf(initialGift == null)
    }

    var recipientSearchQuery by remember { mutableStateOf("") }
    var recipientMode by remember(studentProfile.profileId) { mutableStateOf(RecipientSelectionMode.CLASSMATES) }
    val classKey = selectedSchoolClassUid.takeIf { recipientMode == RecipientSelectionMode.SCHOOL }
    var selectedRecipientId by remember(initialRecipientId, studentProfile.profileId, recipientMode, classKey) {
        mutableStateOf(
            if (recipientMode == RecipientSelectionMode.CLASSMATES) initialRecipientId.orEmpty().trim().uppercase()
            else ""
        )
    }
    var manualRecipientId by remember(studentProfile.profileId, recipientMode) { mutableStateOf("") }

    LaunchedEffect(recipientMode) {
        if (recipientMode == RecipientSelectionMode.SCHOOL) {
            viewModel.loadSchoolClassesIfNeeded()
        }
    }

    var customWish by remember { mutableStateOf("") }
    var isAnonymous by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf(GiftFilterCategory.ALL) }

    var isSending by remember { mutableStateOf(false) }
    var resultDialogText by remember { mutableStateOf<String?>(null) }
    var isSuccessResult by remember { mutableStateOf(false) }

    val selectedGift = rewards.find { it.id == selectedGiftId } ?: rewards.firstOrNull()
    val giftCost = selectedGift?.costStars ?: 50

    val filteredGifts = remember(rewards, selectedCategory) {
        when (selectedCategory) {
            GiftFilterCategory.ALL -> rewards
            GiftFilterCategory.BUDGET -> rewards.filter { it.costStars <= 50 }
            GiftFilterCategory.MEDIUM -> rewards.filter { it.costStars in 51..200 }
            GiftFilterCategory.PREMIUM -> rewards.filter { it.costStars >= 250 }
        }
    }

    // Comprehensive list of all available classmates
    val allRecipients = remember(classmates, starLeaders) {
        val fromClass = classmates.filter { !it.isCurrentUser }.map {
            RecipientOption(
                id = it.gamificationId,
                name = "${it.firstName} ${it.lastName}".trim(),
                subtitle = if (it.gamificationId.isNotEmpty()) "ID: ${it.gamificationId}" else "",
                isBirthday = it.isBirthdayToday
            )
        }
        val fromLeaders = starLeaders.filter { !it.isCurrentUser && it.gamificationId.isNotBlank() }.map {
            RecipientOption(
                id = it.gamificationId,
                name = it.name,
                subtitle = if (it.className.isNotEmpty()) "${it.className} • ID: ${it.gamificationId}" else "ID: ${it.gamificationId}",
                isBirthday = false
            )
        }
        (fromClass + fromLeaders).availableGiftRecipients()
    }

    val schoolRecipients = remember(schoolClassStudents, selectedSchoolClassUid, schoolClasses, isSchoolStudentsLoading) {
        if (isSchoolStudentsLoading) return@remember emptyList<RecipientOption>()
        val clsName = schoolClasses.firstOrNull { it.uid == selectedSchoolClassUid }?.displayName.orEmpty()
        schoolClassStudents.filter { !it.isCurrentUser }.map {
            RecipientOption(
                id = it.gamificationId,
                name = "${it.firstName} ${it.lastName}".trim(),
                subtitle = listOfNotNull(
                    clsName.takeIf { c -> c.isNotBlank() },
                    it.gamificationId.takeIf { id -> id.isNotBlank() }?.let { id -> "ID: $id" }
                ).joinToString(" • "),
                isBirthday = it.isBirthdayToday
            )
        }.availableGiftRecipients()
    }

    val activeSourceRecipients = if (recipientMode == RecipientSelectionMode.SCHOOL) schoolRecipients else allRecipients

    val filteredRecipients = remember(activeSourceRecipients, recipientSearchQuery) {
        if (recipientSearchQuery.isBlank()) {
            activeSourceRecipients
        } else {
            activeSourceRecipients.filter {
                it.name.contains(recipientSearchQuery, ignoreCase = true) ||
                it.id.contains(recipientSearchQuery, ignoreCase = true)
            }
        }
    }

    val recipient = resolveGiftRecipient(
        recipientMode, selectedRecipientId, manualRecipientId, allRecipients, schoolRecipients, selfRecipient
    )
    val unknownManualId = recipientMode == RecipientSelectionMode.MANUAL &&
        manualRecipientId.isNotBlank() && recipient == null
    val userCoins = gamification.coinsCount
    val isInfinite = gamification.infiniteStarsOverride
    val canAfford = userCoins >= giftCost
    val canSend = canAfford && recipient != null && !selectedGift?.id.isNullOrBlank() && !isSending
    var showConfirmation by remember(
        recipient, recipientMode, studentProfile.profileId, selectedGift, customWish, isAnonymous, canAfford
    ) { mutableStateOf(false) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                modifier = Modifier.statusBarsPadding(),
                title = {
                    Text(
                        text = "Отправить подарок",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    ExpressiveIconButton(tooltipText = "Назад", onClick = { viewModel.closeGiftSend() }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Назад"
                        )
                    }
                },
                actions = {
                    Surface(
                        shape = PillShape,
                        color = StarGold.copy(alpha = 0.15f),
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = null,
                                tint = StarGold,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isInfinite) "∞" else "$userCoins",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 8.dp,
                shadowElevation = 12.dp,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = selectedGift?.title ?: "Подарок",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            val statusText = when {
                                selectedGift == null -> "Список подарков пока недоступен"
                                isInfinite && !canAfford -> "Для отправки нужно реальных звёзд: $giftCost"
                                !canAfford -> "Не хватает звезд на балансе"
                                unknownManualId -> "Получатель не найден в доступных списках"
                                recipient == null -> "Выберите получателя"
                                recipient == selfRecipient -> recipient.name
                                else -> "Получатель: ${recipient.name} • ID: ${recipient.id}"
                            }
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (!canAfford || unknownManualId) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "$giftCost",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = StarGold
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = null,
                                tint = StarGold,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Button(
                        onClick = {
                            if (canSend && !isSending) showConfirmation = true
                        },
                        enabled = canSend,
                        shape = PillShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        if (isSending) {
                            M3CircularWavyLoader(size = 24.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Отправка...")
                        } else {
                            Text("Проверить данные", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
        ) {
            // Section 1: Selected Gift (Prominent Card) or Catalog
            if (selectedGift != null && !isChangingGift) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = ExpressiveCardShape,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                        ),
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(80.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(MaterialTheme.colorScheme.surface),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val animUrl = selectedGift.animationUrl ?: selectedGift.iconName
                                    if (!animUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = ImageRequest.Builder(context)
                                                .data(animUrl)
                                                .memoryCachePolicy(CachePolicy.ENABLED)
                                                .diskCachePolicy(CachePolicy.ENABLED)
                                                .crossfade(false)
                                                .build(),
                                            contentDescription = selectedGift.title,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.size(72.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(14.dp))

                                Column {
                                    Surface(
                                        shape = PillShape,
                                        color = MaterialTheme.colorScheme.primary
                                    ) {
                                        Text(
                                            text = "Выбранный подарок",
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = selectedGift.title,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = "${selectedGift.costStars}",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = StarGold
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Icon(
                                            imageVector = Icons.Rounded.Star,
                                            contentDescription = null,
                                            tint = StarGold,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        if (selectedGift.remainingStock != null) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "• Осталось: ${selectedGift.remainingStock} шт.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }

                            TextButton(
                                onClick = { isChangingGift = true },
                                shape = PillShape
                            ) {
                                Text("Изменить")
                            }
                        }
                    }
                }
            } else {
                // Changing or choosing gift
                item {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "1. Выберите подарок",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            if (selectedGift != null) {
                                TextButton(onClick = { isChangingGift = false }) {
                                    Text("Скрыть")
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(GiftFilterCategory.entries) { category ->
                                val isCatSelected = selectedCategory == category
                                FilterChip(
                                    selected = isCatSelected,
                                    onClick = { selectedCategory = category },
                                    label = { Text(category.label) },
                                    shape = PillShape,
                                    leadingIcon = if (isCatSelected) {
                                        { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(14.dp)) }
                                    } else null
                                )
                            }
                        }
                    }
                }

                val giftPairs = filteredGifts.chunked(2)
                items(giftPairs) { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        pair.forEach { giftItem ->
                            val isSelected = giftItem.id == selectedGiftId
                            Box(modifier = Modifier.weight(1f)) {
                                GiftItemCard(
                                    gift = giftItem,
                                    isSelected = isSelected,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        selectedGiftId = giftItem.id
                                        isChangingGift = false
                                    }
                                )
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            // Section 2: Recipient Selection
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = ExpressiveCardShape,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "2. Кому отправить?",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Выберите ученика из списка одноклассников или введите ID вручную",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        // Mode Selector: Classmates vs School vs Manual ID
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            item {
                                FilterChip(
                                    selected = recipientMode == RecipientSelectionMode.CLASSMATES,
                                    onClick = { recipientMode = RecipientSelectionMode.CLASSMATES },
                                    label = { Text("Одноклассники (${allRecipients.size})") },
                                    shape = PillShape
                                )
                            }
                            item {
                                FilterChip(
                                    selected = recipientMode == RecipientSelectionMode.SCHOOL,
                                    onClick = { recipientMode = RecipientSelectionMode.SCHOOL },
                                    label = { Text("Вся школа") },
                                    shape = PillShape
                                )
                            }
                            item {
                                FilterChip(
                                    selected = recipientMode == RecipientSelectionMode.MANUAL,
                                    onClick = { recipientMode = RecipientSelectionMode.MANUAL },
                                    label = { Text("Ввести ID") },
                                    shape = PillShape
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        if (recipientMode == RecipientSelectionMode.SCHOOL) {
                            if (schoolClasses.isNotEmpty()) {
                                val parsedClasses = remember(schoolClasses) {
                                    schoolClasses.map { cls ->
                                        val clean = cls.displayName.trim()
                                        val dashIdx = clean.indexOf('-')
                                        if (dashIdx > 0) {
                                            Triple(
                                                clean.substring(0, dashIdx).trim(),
                                                clean.substring(dashIdx + 1).trim(),
                                                cls
                                            )
                                        } else {
                                            val digits = clean.takeWhile { it.isDigit() }
                                            val rest = clean.drop(digits.length).trim()
                                            if (digits.isNotEmpty() && rest.isNotEmpty()) {
                                                Triple(digits, rest, cls)
                                            } else {
                                                Triple(clean, "", cls)
                                            }
                                        }
                                    }
                                }
                                val parallels = remember(parsedClasses) {
                                    parsedClasses.map { it.first }
                                        .distinct()
                                        .sortedWith(compareBy<String> { it.toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it })
                                }
                                val selectedTriple = parsedClasses.find { it.third.uid == selectedSchoolClassUid }
                                    ?: parsedClasses.firstOrNull()
                                var selectedParallel by remember(selectedTriple?.first) {
                                    mutableStateOf(selectedTriple?.first ?: parallels.firstOrNull().orEmpty())
                                }
                                val lettersForParallel = remember(parsedClasses, selectedParallel) {
                                    parsedClasses.filter { it.first == selectedParallel }
                                }

                                Text(
                                    text = "Параллель:",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    items(parallels) { parallel ->
                                        FilterChip(
                                            selected = parallel == selectedParallel,
                                            onClick = {
                                                selectedParallel = parallel
                                                val currentLetter = selectedTriple?.second.orEmpty()
                                                val candidates = parsedClasses.filter { it.first == parallel }
                                                val target = candidates.find { it.second.equals(currentLetter, ignoreCase = true) }
                                                    ?: candidates.firstOrNull()
                                                if (target != null && target.third.uid != selectedSchoolClassUid) {
                                                    viewModel.selectSchoolClass(target.third.uid)
                                                }
                                            },
                                            label = { Text("$parallel кл.") },
                                            shape = PillShape
                                        )
                                    }
                                }

                                val hasLetters = lettersForParallel.any { it.second.isNotBlank() }
                                if (hasLetters) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = "Буква:",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        items(lettersForParallel) { (_, letter, cls) ->
                                            FilterChip(
                                                selected = cls.uid == selectedSchoolClassUid,
                                                onClick = { viewModel.selectSchoolClass(cls.uid) },
                                                label = { Text(letter.ifBlank { cls.displayName }) },
                                                shape = PillShape
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                            }
                            if (isSchoolStudentsLoading) {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 10.dp)
                                )
                            }
                        }

                        if (recipientMode != RecipientSelectionMode.MANUAL) {
                            OutlinedTextField(
                                value = recipientSearchQuery,
                                onValueChange = { recipientSearchQuery = it },
                                placeholder = { Text("Поиск по имени или ID...") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Search, contentDescription = null)
                                },
                                trailingIcon = {
                                    if (recipientSearchQuery.isNotEmpty()) {
                                        ExpressiveIconButton(tooltipText = "Очистить", onClick = { recipientSearchQuery = "" }) {
                                            Icon(Icons.Rounded.Clear, contentDescription = "Очистить")
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = PillShape,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            // Option: Gifting to oneself
                            val isSelfSelected = recipient == selfRecipient
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (isSelfSelected)
                                    MaterialTheme.colorScheme.primaryContainer
                                else
                                    MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = if (isSelfSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        selectedRecipientId = "SELF"
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .background(if (isSelfSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiaryContainer),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Person,
                                                contentDescription = null,
                                                tint = if (isSelfSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onTertiaryContainer,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }

                                        Spacer(modifier = Modifier.width(12.dp))

                                        Column {
                                            Text(
                                                text = "Подарить себе",
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "${studentProfile.firstName} ${studentProfile.lastName} (Мой профиль)".trim(),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    RadioButton(
                                        selected = isSelfSelected,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            selectedRecipientId = "SELF"
                                        }
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            // Scrollable list of ALL classmates
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (filteredRecipients.isEmpty() &&
                                    !(recipientMode == RecipientSelectionMode.SCHOOL && isSchoolStudentsLoading)
                                ) {
                                    Text(
                                        text = if (recipientSearchQuery.isBlank()) "В этом списке пока нет получателей"
                                        else "Никого не нашли. Проверьте имя или ID.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 8.dp)
                                    )
                                }
                                filteredRecipients.forEach { mate ->
                                    val isMateSelected = recipient == mate
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (isMateSelected)
                                            MaterialTheme.colorScheme.primaryContainer
                                        else
                                            MaterialTheme.colorScheme.surfaceContainerHigh,
                                        border = if (isMateSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                selectedRecipientId = mate.id
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(38.dp)
                                                        .clip(CircleShape)
                                                        .background(if (isMateSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = mate.name.take(1),
                                                        style = MaterialTheme.typography.titleMedium,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (isMateSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer
                                                    )
                                                }

                                                Spacer(modifier = Modifier.width(12.dp))

                                                Column {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Text(
                                                            text = mate.name,
                                                            style = MaterialTheme.typography.bodyLarge,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.onSurface
                                                        )
                                                        if (mate.isBirthday) {
                                                            Spacer(modifier = Modifier.width(6.dp))
                                                            Surface(
                                                                shape = PillShape,
                                                                color = StarGold.copy(alpha = 0.2f)
                                                            ) {
                                                                Text(
                                                                    text = "День рождения",
                                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    color = MaterialTheme.colorScheme.onSurface,
                                                                    fontWeight = FontWeight.Bold
                                                                )
                                                            }
                                                        }
                                                    }
                                                    if (mate.subtitle.isNotEmpty()) {
                                                        Text(
                                                            text = mate.subtitle,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }

                                            RadioButton(
                                                selected = isMateSelected,
                                                onClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    selectedRecipientId = mate.id
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            OutlinedTextField(
                                value = manualRecipientId,
                                onValueChange = { manualRecipientId = it.uppercase() },
                                label = { Text("Gamification ID получателя") },
                                placeholder = { Text("Например: AAC10369") },
                                isError = unknownManualId,
                                supportingText = {
                                    Text(
                                        if (unknownManualId) "ID не найден. Выберите ученика из списка."
                                        else "Можно указать ID из загруженных списков."
                                    )
                                },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Person, contentDescription = null)
                                },
                                trailingIcon = {
                                    if (manualRecipientId.isNotEmpty()) {
                                        ExpressiveIconButton(tooltipText = "Очистить", onClick = { manualRecipientId = "" }) {
                                            Icon(Icons.Rounded.Clear, contentDescription = "Очистить")
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = PillShape,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // Section 3: Wish Input
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = ExpressiveCardShape,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "3. Пожелание к подарку",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = customWish,
                            onValueChange = { if (it.length <= 150) customWish = it },
                            placeholder = { Text("Напишите пожелание (необязательно)...") },
                            supportingText = {
                                Text(
                                    text = "${customWish.length} / 150",
                                    modifier = Modifier.fillMaxWidth(),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            singleLine = false,
                            maxLines = 3,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // Section 4: Privacy Settings
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = ExpressiveCardShape,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (isAnonymous) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = null,
                                tint = if (isAnonymous) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "Отправить анонимно",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Получатель увидит подарок, но не узнает ваше имя",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        ru.mesh.expressive.ui.components.ExpressiveSwitch(
                            checked = isAnonymous,
                            onCheckedChange = { isAnonymous = it }
                        )
                    }
                }
            }
        }
    }

    if (showConfirmation && canSend && recipient != null && selectedGift != null) {
        AlertDialog(
            onDismissRequest = { showConfirmation = false },
            title = { Text("Всё верно?") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text("Получатель", style = MaterialTheme.typography.labelMedium)
                            Text(
                                text = recipient.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            if (recipient.id != "SELF") {
                                Text("ID: ${recipient.id}", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    Text(selectedGift.title.ifBlank { "Подарок" }, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = if (isAnonymous) "Анонимно" else "От вашего имени",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Спишется звёзд", modifier = Modifier.weight(1f))
                        Icon(Icons.Rounded.Star, contentDescription = null, tint = StarGold, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("$giftCost", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmation = false }) { Text("Отмена") }
            },
            confirmButton = {
                Button(onClick = {
                    if (showConfirmation && !isSending) {
                        showConfirmation = false
                        isSending = true
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        viewModel.sendGift(
                            rewardId = selectedGift.id,
                            costStars = giftCost,
                            gamificationId = recipient.id,
                            comment = customWish.trim(),
                            isAnonymous = isAnonymous
                        ) { success, msg ->
                            isSending = false
                            isSuccessResult = success
                            resultDialogText = msg
                        }
                    }
                }) { Text("Подарить") }
            }
        )
    }

    if (resultDialogText != null) {
        AlertDialog(
            onDismissRequest = {
                val wasSuccess = isSuccessResult
                resultDialogText = null
                if (wasSuccess) {
                    viewModel.closeGiftSend()
                }
            },
            icon = {
                Icon(
                    imageVector = if (isSuccessResult) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                    contentDescription = null,
                    tint = if (isSuccessResult) ScoreGreen else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(40.dp)
                )
            },
            title = {
                Text(
                    text = if (isSuccessResult) "Подарок отправлен!" else "Не удалось отправить",
                    fontWeight = FontWeight.Bold
                )
            },
            text = { Text(resultDialogText.orEmpty()) },
            confirmButton = {
                Button(
                    onClick = {
                        val wasSuccess = isSuccessResult
                        resultDialogText = null
                        if (wasSuccess) {
                            viewModel.closeGiftSend()
                        }
                    },
                    shape = PillShape
                ) {
                    Text("Отлично")
                }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 1f)
        )
    }
}

@Composable
fun GiftItemCard(
    gift: RewardItem,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val context = LocalPlatformContext.current
    val animUrl = gift.animationUrl ?: gift.iconName

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .animateContentSize(),
        shape = ExpressiveCardShape,
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (isSelected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                if (!animUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(animUrl)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .crossfade(false)
                            .build(),
                        contentDescription = gift.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(80.dp)
                            .padding(4.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.CardGiftcard,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(44.dp)
                    )
                }

                if (isSelected) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(20.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = gift.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "${gift.costStars}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = StarGold
                )
                Spacer(modifier = Modifier.width(3.dp))
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = null,
                    tint = StarGold,
                    modifier = Modifier.size(15.dp)
                )
            }

            if (gift.remainingStock != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${gift.remainingStock} шт.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                )
            }
        }
    }
}
