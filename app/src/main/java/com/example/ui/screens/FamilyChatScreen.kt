package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.room.FamilyChatMessageEntity
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private const val BUBBLE_GROUP_WINDOW_MS = 3 * 60 * 1000L

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FamilyChatScreen(
    familyName: String,
    announcement: String,
    memberCount: Int,
    onlineFamilyCount: Int,
    pendingInviteCount: Int,
    messages: List<FamilyChatMessageEntity>,
    currentUserId: String,
    hasGroupKey: Boolean,
    connectedCount: Int,
    isHostingGroup: Boolean,
    onSend: (String) -> Unit,
    onRetryUnsent: () -> Unit,
    onOpenMembers: () -> Unit,
    onOpenRadar: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    var chatInput by rememberSaveable { mutableStateOf("") }
    var announcementExpanded by rememberSaveable { mutableStateOf(false) }
    var hasInitializedScroll by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val unsentCount = remember(messages, currentUserId) {
        messages.count {
            isMessageFromMe(it, currentUserId) &&
                it.deliveryStatus == FamilyChatMessageEntity.DELIVERY_SAVED_LOCAL
        }
    }

    val isNearBottom by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            total == 0 || lastVisible == null || lastVisible >= total - 3
        }
    }

    val lastMessageId = messages.lastOrNull()?.id
    LaunchedEffect(messages.size, lastMessageId) {
        if (messages.isEmpty()) return@LaunchedEffect
        val targetIndex = messages.size // +1 for the top encryption notice item
        if (!hasInitializedScroll) {
            hasInitializedScroll = true
            listState.scrollToItem(targetIndex)
        } else {
            val last = messages.last()
            if (isMessageFromMe(last, currentUserId) || isNearBottom) {
                listState.animateScrollToItem(targetIndex)
            }
        }
    }

    val subtitle = when {
        !hasGroupKey -> "Locked · accept invite"
        onlineFamilyCount == 1 -> "1 online · Encrypted"
        onlineFamilyCount > 1 -> "$onlineFamilyCount online · Encrypted"
        connectedCount > 0 -> "$connectedCount nearby · not in family yet"
        isHostingGroup -> "Hosting · waiting for family"
        memberCount == 1 -> "1 member · No phone linked"
        else -> "$memberCount members · No phone linked"
    }
    val subtitleColor = if (hasGroupKey && (onlineFamilyCount > 0 || isHostingGroup)) {
        MaterialTheme.colorScheme.secondary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    val bannerState = remember(hasGroupKey, connectedCount, onlineFamilyCount, unsentCount, pendingInviteCount) {
        when {
            !hasGroupKey -> ChatBannerState(
                icon = Icons.Default.LockOpen,
                text = "Accept an invite or scan QR to unlock chat",
                actionLabel = "Members",
                isAccent = true,
                onAction = onOpenMembers
            )
            connectedCount == 0 -> ChatBannerState(
                icon = Icons.Default.Radar,
                text = "No phone linked — connect on Radar to send live",
                actionLabel = "Radar",
                isAccent = false,
                onAction = onOpenRadar
            )
            onlineFamilyCount == 0 -> ChatBannerState(
                icon = Icons.Default.GroupAdd,
                text = "Phone linked — no family member joined yet",
                actionLabel = "Members",
                isAccent = false,
                onAction = onOpenMembers
            )
            unsentCount > 0 -> ChatBannerState(
                icon = Icons.Default.Schedule,
                text = if (unsentCount == 1) "1 message waiting to send" else "$unsentCount messages waiting to send",
                actionLabel = "Send",
                isAccent = true,
                onAction = onRetryUnsent
            )
            pendingInviteCount > 0 -> ChatBannerState(
                icon = Icons.Default.MarkEmailUnread,
                text = if (pendingInviteCount == 1) "1 pending family invite" else "$pendingInviteCount pending family invites",
                actionLabel = "View",
                isAccent = true,
                onAction = onOpenMembers
            )
            else -> null
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(modifier = Modifier.background(MaterialTheme.colorScheme.surface)) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("family_chat_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back to Family"
                            )
                        }
                    },
                    title = {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onOpenMembers)
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                                .testTag("family_chat_header_info"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FamilyMonogramAvatar(
                                name = familyName,
                                size = 38.dp,
                                showOnlineDot = onlineFamilyCount > 0,
                                usePrimaryTone = true
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = familyName,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = subtitle,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = subtitleColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = onOpenRadar,
                            modifier = Modifier.testTag("family_chat_radar_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Radar,
                                contentDescription = "Open Radar",
                                tint = if (connectedCount > 0) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        IconButton(
                            onClick = onOpenMembers,
                            modifier = Modifier.testTag("family_chat_members_button")
                        ) {
                            BadgedBox(
                                badge = {
                                    if (pendingInviteCount > 0) {
                                        Badge { Text("$pendingInviteCount") }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Group,
                                    contentDescription = "Family members"
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f))
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (bannerState != null) {
                ChatStatusStrip(state = bannerState)
            }

            if (!isPlaceholderFamilyAnnouncement(announcement)) {
                PinnedAnnouncementStrip(
                    text = announcement.trim(),
                    expanded = announcementExpanded,
                    onToggle = { announcementExpanded = !announcementExpanded }
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (messages.isEmpty()) {
                    FamilyChatEmptyState(
                        familyName = familyName,
                        hasGroupKey = hasGroupKey,
                        onQuickSend = onSend
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("family_chat_list"),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)
                    ) {
                        item(key = "encryption_notice") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Lock,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Text(
                                            text = "End-to-end encrypted · stays on your devices",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }

                        itemsIndexed(messages, key = { _, msg -> msg.id }) { index, msg ->
                            val prev = messages.getOrNull(index - 1)
                            val next = messages.getOrNull(index + 1)
                            val isMe = isMessageFromMe(msg, currentUserId)
                            val showDateHeader = prev == null || !isSameCalendarDay(prev.timestamp, msg.timestamp)
                            val sameAsPrev = prev != null &&
                                !showDateHeader &&
                                isSameSender(prev, msg, currentUserId) &&
                                (msg.timestamp - prev.timestamp) in 0..BUBBLE_GROUP_WINDOW_MS
                            val sameAsNext = next != null &&
                                isSameCalendarDay(msg.timestamp, next.timestamp) &&
                                isSameSender(msg, next, currentUserId) &&
                                (next.timestamp - msg.timestamp) in 0..BUBBLE_GROUP_WINDOW_MS

                            if (showDateHeader) {
                                DateSeparatorPill(
                                    label = formatDateSeparator(msg.timestamp),
                                    modifier = Modifier.padding(
                                        top = if (index == 0) 0.dp else 14.dp,
                                        bottom = 10.dp
                                    )
                                )
                            } else {
                                Spacer(modifier = Modifier.height(if (sameAsPrev) 3.dp else 10.dp))
                            }

                            ModernMessageRow(
                                msg = msg,
                                isMe = isMe,
                                showSenderName = !isMe && !sameAsPrev,
                                showAvatar = !isMe && !sameAsNext,
                                sameAsPrev = sameAsPrev,
                                sameAsNext = sameAsNext
                            )
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = !isNearBottom,
                        enter = fadeIn() + scaleIn(),
                        exit = fadeOut() + scaleOut(),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(12.dp)
                    ) {
                        SmallFloatingActionButton(
                            onClick = {
                                scope.launch {
                                    listState.animateScrollToItem(messages.size)
                                }
                            },
                            shape = CircleShape,
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("family_chat_scroll_bottom")
                        ) {
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Jump to latest message"
                            )
                        }
                    }
                }
            }

            FamilyChatComposer(
                value = chatInput,
                onValueChange = { chatInput = it },
                familyName = familyName,
                enabled = hasGroupKey,
                onSend = {
                    val trimmed = chatInput.trim()
                    if (trimmed.isNotEmpty()) {
                        onSend(trimmed)
                        chatInput = ""
                    }
                }
            )
        }
    }
}

private data class ChatBannerState(
    val icon: ImageVector,
    val text: String,
    val actionLabel: String,
    val isAccent: Boolean,
    val onAction: () -> Unit
)

@Composable
private fun ChatStatusStrip(state: ChatBannerState) {
    val container = if (state.isAccent) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val content = if (state.isAccent) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(color = container, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = state.icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = state.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = state.onAction,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("family_chat_banner_action")
            ) {
                Text(state.actionLabel, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun PinnedAnnouncementStrip(
    text: String,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .testTag("family_chat_pinned_announcement")
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.PushPin,
                    contentDescription = "Pinned note",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = text,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = if (expanded) 6 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse pinned note" else "Expand pinned note",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FamilyChatEmptyState(
    familyName: String,
    hasGroupKey: Boolean,
    onQuickSend: (String) -> Unit
) {
    val quickReplies = remember { listOf("I'm safe", "On my way", "Where are you?") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.ChatBubbleOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "Say hi to $familyName",
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "End-to-end encrypted · stays on your devices",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (hasGroupKey) {
            Spacer(modifier = Modifier.height(20.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickReplies.forEach { reply ->
                    AssistChip(
                        onClick = { onQuickSend(reply) },
                        label = { Text(reply, fontWeight = FontWeight.Medium) },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DateSeparatorPill(
    label: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun ModernMessageRow(
    msg: FamilyChatMessageEntity,
    isMe: Boolean,
    showSenderName: Boolean,
    showAvatar: Boolean,
    sameAsPrev: Boolean,
    sameAsNext: Boolean
) {
    val timeStr = remember(msg.timestamp) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.timestamp))
    }
    val bubbleShape = if (isMe) {
        RoundedCornerShape(
            topStart = 20.dp,
            bottomStart = 20.dp,
            topEnd = if (sameAsPrev) 6.dp else 20.dp,
            bottomEnd = if (sameAsNext) 6.dp else 4.dp
        )
    } else {
        RoundedCornerShape(
            topEnd = 20.dp,
            bottomEnd = 20.dp,
            topStart = if (sameAsPrev) 6.dp else 20.dp,
            bottomStart = if (sameAsNext) 6.dp else 4.dp
        )
    }

    val bubbleColor = if (isMe) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surface
    }
    val textColor = if (isMe) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val metaColor = if (isMe) {
        MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.82f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val senderAccent = rememberSenderAccentColor(msg.senderId.ifBlank { msg.senderName })

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isMe) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isMe) {
            Box(
                modifier = Modifier.width(30.dp),
                contentAlignment = Alignment.BottomStart
            ) {
                if (showAvatar) {
                    FamilyMonogramAvatar(
                        name = msg.senderName.ifBlank { "Member" },
                        size = 28.dp,
                        showOnlineDot = false,
                        usePrimaryTone = false
                    )
                }
            }
            Spacer(modifier = Modifier.width(6.dp))
        }

        Surface(
            shape = bubbleShape,
            color = bubbleColor,
            border = if (isMe) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)),
            modifier = Modifier.widthIn(min = 76.dp, max = 304.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
            ) {
                if (showSenderName) {
                    Text(
                        text = msg.senderName.ifBlank { "Member" },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = senderAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 2.dp)
                    )
                }
                Text(
                    text = msg.messageText,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                    color = textColor
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (msg.isEncrypted) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Encrypted",
                            tint = metaColor,
                            modifier = Modifier.size(10.dp)
                        )
                    }
                    Text(
                        text = timeStr,
                        fontSize = 11.sp,
                        color = metaColor
                    )
                    if (isMe) {
                        val (statusIcon, statusDesc) = when (msg.deliveryStatus) {
                            FamilyChatMessageEntity.DELIVERY_DELIVERED -> Icons.Default.DoneAll to "Delivered"
                            FamilyChatMessageEntity.DELIVERY_SENT -> Icons.Default.Done to "Sent"
                            else -> Icons.Default.Schedule to "Waiting to send"
                        }
                        Icon(
                            imageVector = statusIcon,
                            contentDescription = statusDesc,
                            tint = if (msg.deliveryStatus == FamilyChatMessageEntity.DELIVERY_DELIVERED) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                metaColor
                            },
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FamilyChatComposer(
    value: String,
    onValueChange: (String) -> Unit,
    familyName: String,
    enabled: Boolean,
    onSend: () -> Unit
) {
    val canSend = enabled && value.isNotBlank()
    val sendBg by animateColorAsState(
        targetValue = if (canSend) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        label = "send_button_bg"
    )
    val sendFg by animateColorAsState(
        targetValue = if (canSend) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "send_button_fg"
    )

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    placeholder = {
                        Text(
                            text = if (enabled) "Message $familyName…" else "Accept an invite to chat",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    shape = RoundedCornerShape(24.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("family_chat_input")
                )
                IconButton(
                    onClick = onSend,
                    enabled = canSend,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(sendBg)
                        .testTag("family_chat_send_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send family message",
                        tint = sendFg,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberSenderAccentColor(senderKey: String): Color {
    val palette = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.secondary,
        MaterialTheme.colorScheme.onPrimaryContainer,
        MaterialTheme.colorScheme.onSecondaryContainer
    )
    return palette[abs(senderKey.uppercase(Locale.ROOT).hashCode()) % palette.size]
}

private fun isMessageFromMe(msg: FamilyChatMessageEntity, currentUserId: String): Boolean {
    return msg.isFromMe || (msg.senderId.isNotBlank() && msg.senderId.equals(currentUserId, ignoreCase = true))
}

private fun isSameSender(
    a: FamilyChatMessageEntity,
    b: FamilyChatMessageEntity,
    currentUserId: String
): Boolean {
    val aMe = isMessageFromMe(a, currentUserId)
    val bMe = isMessageFromMe(b, currentUserId)
    if (aMe || bMe) return aMe && bMe
    return if (a.senderId.isNotBlank() && b.senderId.isNotBlank()) {
        a.senderId.equals(b.senderId, ignoreCase = true)
    } else {
        a.senderName.equals(b.senderName, ignoreCase = true)
    }
}

private fun formatDateSeparator(timestamp: Long): String {
    val now = System.currentTimeMillis()
    if (isSameCalendarDay(timestamp, now)) return "Today"
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
    if (isSameCalendarDay(timestamp, yesterday)) return "Yesterday"
    return SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date(timestamp))
}
