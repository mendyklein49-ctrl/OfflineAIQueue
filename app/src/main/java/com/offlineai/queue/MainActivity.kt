package com.offlineai.queue

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.rememberAsyncImagePainter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNecessaryPermissions()
        val initialGroupId = intent?.getStringExtra("multiAskGroupId")

        setContent {
            val chatVm: ChatViewModel = viewModel()
            val keysVm: KeysViewModel = viewModel()
            val darkMode by keysVm.darkMode.collectAsState()

            val colorScheme = if (darkMode) {
                darkColorScheme(
                    primary = Color(0xFF10A37F),
                    background = Color(0xFF121212),
                    surface = Color(0xFF1E1E1E),
                    surfaceVariant = Color(0xFF2A2A2A)
                )
            } else {
                lightColorScheme(
                    primary = Color(0xFF10A37F),
                    background = Color(0xFFF7F7F8),
                    surface = Color.White
                )
            }

            MaterialTheme(colorScheme = colorScheme) {
                OfflineAiApp(
                    chatVm = chatVm,
                    keysVm = keysVm,
                    initialCompareGroupId = initialGroupId
                )
            }
        }
    }

    private fun requestNecessaryPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES)
                != PackageManager.PERMISSION_GRANTED
            ) perms.add(Manifest.permission.READ_MEDIA_IMAGES)
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED
            ) perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (perms.isNotEmpty()) permissionLauncher.launch(perms.toTypedArray())
    }
}

sealed class Screen {
    object Chats : Screen()
    object Keys : Screen()
    object Settings : Screen()
    data class ChatDetail(val chatId: String) : Screen()
    data class Compare(val groupId: String) : Screen()
}

@Composable
fun OfflineAiApp(
    chatVm: ChatViewModel,
    keysVm: KeysViewModel,
    initialCompareGroupId: String?
) {
    var currentScreen by remember {
        mutableStateOf<Screen>(
            if (initialCompareGroupId != null) Screen.Compare(initialCompareGroupId) else Screen.Chats
        )
    }
    var showMultiAskDialog by remember { mutableStateOf(false) }
    val isWifiConnected by chatVm.isWifiConnected.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarEvent by chatVm.snackbarMessage.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(snackbarEvent) {
        snackbarEvent?.let { (msg, uri) ->
            val res = snackbarHostState.showSnackbar(
                message = msg,
                actionLabel = if (uri != null) "Open" else null,
                duration = SnackbarDuration.Short
            )
            if (res == SnackbarResult.ActionPerformed && uri != null) {
                ImageHelper.openInGallery(context, uri)
            }
            chatVm.clearSnackbar()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (currentScreen is Screen.Chats || currentScreen is Screen.Keys || currentScreen is Screen.Settings) {
                NavigationBar {
                    NavigationBarItem(
                        selected = currentScreen is Screen.Chats,
                        onClick = { currentScreen = Screen.Chats },
                        icon = { Icon(Icons.Default.Chat, null) },
                        label = { Text("Chats") }
                    )
                    NavigationBarItem(
                        selected = currentScreen is Screen.Keys,
                        onClick = { currentScreen = Screen.Keys },
                        icon = { Icon(Icons.Default.Key, null) },
                        label = { Text("AI Keys") }
                    )
                    NavigationBarItem(
                        selected = currentScreen is Screen.Settings,
                        onClick = { currentScreen = Screen.Settings },
                        icon = { Icon(Icons.Default.Settings, null) },
                        label = { Text("Settings") }
                    )
                }
            }
        },
        floatingActionButton = {
            if (currentScreen is Screen.Chats) {
                ExtendedFloatingActionButton(
                    onClick = { showMultiAskDialog = true },
                    icon = { Icon(Icons.Default.Add, null) },
                    text = { Text("New Multi-Ask") },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = Color.White
                )
            }
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            if (!isWifiConnected) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFFB45309))
                        .padding(vertical = 6.dp, horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "⏳ Offline - messages will send when Wi-Fi returns",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            when (val screen = currentScreen) {
                is Screen.Chats -> ChatsListScreen(
                    chatVm = chatVm,
                    onOpenChat = { currentScreen = Screen.ChatDetail(it) }
                )
                is Screen.Keys -> KeysManagerScreen(keysVm = keysVm)
                is Screen.Settings -> SettingsScreen(keysVm = keysVm)
                is Screen.ChatDetail -> ChatScreen(
                    chatId = screen.chatId,
                    chatVm = chatVm,
                    keysVm = keysVm,
                    onBack = { currentScreen = Screen.Chats },
                    onOpenCompare = { grp -> currentScreen = Screen.Compare(grp) }
                )
                is Screen.Compare -> CompareScreen(
                    groupId = screen.groupId,
                    chatVm = chatVm,
                    onBack = { currentScreen = Screen.Chats }
                )
            }
        }
    }

    if (showMultiAskDialog) {
        MultiAskDialog(
            profiles = keysVm.profiles.collectAsState().value.filter { it.isEnabled },
            onDismiss = { showMultiAskDialog = false },
            onSend = { selectedIds, prompt, imageUri, isImageMode ->
                val groupId = chatVm.sendMultiAsk(selectedIds, prompt, imageUri, isImageMode)
                showMultiAskDialog = false
                currentScreen = Screen.Compare(groupId)
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatsListScreen(
    chatVm: ChatViewModel,
    onOpenChat: (String) -> Unit
) {
    val summaries by chatVm.chatSummaries.collectAsState()
    val query by chatVm.searchQuery.collectAsState()
    var menuChat by remember { mutableStateOf<ChatSummary?>(null) }
    var renameTarget by remember { mutableStateOf<ChatSummary?>(null) }
    var renameText by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = "Offline AI Queue",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
        )

        OutlinedTextField(
            value = query,
            onValueChange = { chatVm.setSearchQuery(it) },
            placeholder = { Text("Search AI chats...") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            singleLine = true,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        )

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(summaries, key = { it.profile.id }) { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = { onOpenChat(item.profile.id) },
                            onLongClick = { menuChat = item }
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                            .background(Color(item.profile.colorHex)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = item.profile.avatarLetter,
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = item.displayName,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp,
                                modifier = Modifier.weight(1f, fill = false),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (item.isPinned) {
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.Default.PushPin,
                                    contentDescription = "Pinned",
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = item.lastMessagePreview,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        if (item.lastTimestamp > 0L) {
                            Text(
                                text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(item.lastTimestamp)),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (item.unreadCount > 0) {
                            Spacer(Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = item.unreadCount.toString(),
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(start = 78.dp), thickness = 0.5.dp)
            }
        }
    }

    menuChat?.let { target ->
        AlertDialog(
            onDismissRequest = { menuChat = null },
            title = { Text(target.displayName) },
            text = {
                Column {
                    ListItem(
                        headlineContent = { Text(if (target.isPinned) "Unpin Chat" else "Pin Chat") },
                        leadingContent = { Icon(Icons.Default.PushPin, null) },
                        modifier = Modifier.clickable {
                            chatVm.togglePinChat(target.profile.id)
                            menuChat = null
                        }
                    )
                    ListItem(
                        headlineContent = { Text("Rename Chat") },
                        leadingContent = { Icon(Icons.Default.Edit, null) },
                        modifier = Modifier.clickable {
                            renameTarget = target
                            renameText = target.displayName
                            menuChat = null
                        }
                    )
                    ListItem(
                        headlineContent = { Text("Delete Whole Chat", color = MaterialTheme.colorScheme.error) },
                        leadingContent = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                        modifier = Modifier.clickable {
                            chatVm.deleteChat(target.profile.id)
                            menuChat = null
                        }
                    )
                }
            },
            confirmButton = { TextButton(onClick = { menuChat = null }) { Text("Close") } }
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Chat") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("Chat Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (renameText.isNotBlank()) chatVm.renameChat(target.profile.id, renameText)
                    renameTarget = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    chatId: String,
    chatVm: ChatViewModel,
    keysVm: KeysViewModel,
    onBack: () -> Unit,
    onOpenCompare: (String) -> Unit
) {
    val context = LocalContext.current
    val profile = keysVm.profiles.collectAsState().value.find { it.id == chatId } ?: return
    val messages by chatVm.getMessages(chatId).collectAsState(initial = emptyList())
    val isWifi by chatVm.isWifiConnected.collectAsState()
    val downloadSettings by keysVm.downloadSettings.collectAsState()
    val downloadProgress by chatVm.downloadManager.progress.collectAsState()

    var inputText by remember { mutableStateOf("") }
    var selectedImageUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var replyToMessage by remember { mutableStateOf<Message?>(null) }
    var showPlusSheet by remember { mutableStateOf(false) }
    var showHeaderMenu by remember { mutableStateOf(false) }
    var contextMessage by remember { mutableStateOf<Message?>(null) }
    var deleteConfirmMessage by remember { mutableStateOf<Message?>(null) }
    var downloadSheetMessage by remember { mutableStateOf<Message?>(null) }
    var fullScreenImageIndex by remember { mutableStateOf<Int?>(null) }
    var promptInfoMessage by remember { mutableStateOf<Message?>(null) }

    var multiSelectMode by remember { mutableStateOf(false) }
    var selectedMessageIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val listState = rememberLazyListState()
    LaunchedEffect(chatId) { chatVm.clearUnread(chatId) }
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(5)
    ) { uris ->
        if (uris.isNotEmpty()) selectedImageUris = selectedImageUris + uris
    }

    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) selectedImageUris = selectedImageUris + uri
    }

    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) cameraUri?.let { selectedImageUris = selectedImageUris + it }
    }

    Scaffold(
        topBar = {
            if (multiSelectMode) {
                TopAppBar(
                    title = { Text("${selectedMessageIds.size} selected") },
                    navigationIcon = {
                        IconButton(onClick = {
                            multiSelectMode = false
                            selectedMessageIds = emptySet()
                        }) { Icon(Icons.Default.Close, null) }
                    },
                    actions = {
                        IconButton(onClick = {
                            val selectedImgs = messages.filter {
                                it.id in selectedMessageIds && it.imagePath != null
                            }
                            selectedImgs.forEach { chatVm.downloadImage(it, profile.name) }
                            multiSelectMode = false
                            selectedMessageIds = emptySet()
                        }) { Icon(Icons.Default.Download, "Download Selected") }
                        IconButton(onClick = {
                            val toDelete = messages.filter { it.id in selectedMessageIds }
                            chatVm.deleteMultipleMessages(toDelete)
                            multiSelectMode = false
                            selectedMessageIds = emptySet()
                        }) { Icon(Icons.Default.Delete, "Delete Selected") }
                    }
                )
            } else {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                        }
                    },
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color(profile.colorHex)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(profile.avatarLetter, color = Color.White, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(profile.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "${profile.model} •${if (isWifi) "Online" else "Waiting for Wi-Fi"}",
                                    fontSize = 11.sp,
                                    color = if (isWifi) Color(0xFF10A37F) else Color(0xFFD97706),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    actions = {
                        Box {
                            IconButton(onClick = { showHeaderMenu = true }) {
                                Icon(Icons.Default.MoreVert, "Menu")
                            }
                            DropdownMenu(
                                expanded = showHeaderMenu,
                                onDismissRequest = { showHeaderMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("⬇ Download All Images in This Chat") },
                                    onClick = {
                                        showHeaderMenu = false
                                        chatVm.downloadAllInChat(chatId, profile.name)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Clear Chat") },
                                    onClick = {
                                        showHeaderMenu = false
                                        chatVm.clearChat(chatId)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete Chat", color = MaterialTheme.colorScheme.error) },
                                    onClick = {
                                        showHeaderMenu = false
                                        chatVm.deleteChat(chatId)
                                        onBack()
                                    }
                                )
                            }
                        }
                    }
                )
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.padding(innerPadding).fillMaxSize()) {
            if (downloadProgress.isDownloading) {
                LinearProgressIndicator(
                    progress = { downloadProgress.completed.toFloat() / downloadProgress.total.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Downloading ${downloadProgress.completed}/${downloadProgress.total}...",
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            if (selectedImageUris.isNotEmpty() && !profile.provider.supportsVision) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFFFEF3C7))
                        .padding(8.dp)
                ) {
                    Text(
                        "⚠️ This model (${profile.name}) cannot see images. Text will still be sent.",
                        color = Color(0xFF92400E),
                        fontSize = 12.sp
                    )
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(messages, key = { it.id }) { msg ->
                    val isSelected = msg.id in selectedMessageIds
                    val replyTarget = msg.replyToMessageId?.let { rid -> messages.find { it.id == rid } }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                                else Color.Transparent
                            )
                            .pointerInput(msg.id) {
                                detectHorizontalDragGestures { _, dragAmount ->
                                    if (dragAmount < -40f) {
                                        replyToMessage = msg
                                    }
                                }
                            }
                    ) {
                        MessageBubble(
                            message = msg,
                            profile = profile,
                            replyTarget = replyTarget,
                            showDownloadButton = downloadSettings.showDownloadButtonOnImages,
                            isAlreadySaved = ImageHelper.isAlreadyDownloaded(context, msg),
                            onClick = {
                                if (multiSelectMode) {
                                    selectedMessageIds = if (isSelected) {
                                        selectedMessageIds - msg.id
                                    } else {
                                        selectedMessageIds + msg.id
                                    }
                                }
                            },
                            onLongClick = { contextMessage = msg },
                            onImageClick = {
                                val chatImages = messages.filter { it.imagePath != null }
                                val idx = chatImages.indexOfFirst { it.id == msg.id }
