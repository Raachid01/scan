package com.example

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.R
import com.example.data.LocalFileStore
import com.example.data.ScanRepository
import com.example.model.DocType
import com.example.model.ScannedDocument
import com.example.model.UiState
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.signOut
import com.example.ui.screens.CameraScanScreen
import com.example.ui.screens.CropEditorScreen
import com.example.ui.screens.DocumentDetailScreen
import com.example.ui.screens.FilesScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MeScreen
import com.example.ui.screens.PdfExportHelper
import com.example.ui.screens.ToolsScreen
import com.example.ui.theme.AppLocaleManager
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ScanPdfTheme
import com.example.ui.viewmodel.ScanViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

object Routes {
    const val HOME = "home"
    const val FILES = "files"
    const val TOOLS = "tools"
    const val ME = "me"
    const val CAMERA = "camera/{docType}?targetDocId={targetDocId}&pageCount={pageCount}"
    const val CROP_EDITOR = "crop_editor"
    const val DOC_DETAIL = "document_detail/{docId}"

    fun cameraRoute(docType: DocType, targetDocId: String? = null, pageCount: Int = 0): String {
        val base = "camera/${docType.name}"
        return if (targetDocId != null) "$base?targetDocId=$targetDocId&pageCount=$pageCount" else base
    }

    fun docDetailRoute(docId: String): String = "document_detail/$docId"
}

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ScanPdfTheme(darkTheme = true) {
                AppContent()
            }
        }
    }
}

@Composable
fun AppContent() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
    } else {
        key(user.uid) {
            AuthenticatedShell(
                currentUserId = user.uid,
                userDisplayName = user.displayName ?: "ScanPDF User",
                userEmail = user.email
            )
        }
    }
}

@Composable
private fun AuthenticatedShell(
    currentUserId: String,
    userDisplayName: String,
    userEmail: String?
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }

    val viewModel: ScanViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                val repository = ScanRepository(db, LocalFileStore(app))
                ScanViewModel(
                    app = app,
                    repository = repository,
                    currentUserId = currentUserId,
                    userDisplayName = userDisplayName,
                    userEmail = userEmail
                )
            }
        }
    )

    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val documentsState by viewModel.documentsState.collectAsStateWithLifecycle()
    val filteredDocsState by viewModel.filteredDocumentsState.collectAsStateWithLifecycle()
    val userSettings by viewModel.userSettings.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedFolder by viewModel.selectedFolder.collectAsStateWithLifecycle()
    val selectedDocIds by viewModel.selectedDocIds.collectAsStateWithLifecycle()
    val draftState by viewModel.draftState.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.toastMessage.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    var pendingImportDocType by remember { mutableStateOf(DocType.DOCUMENT) }
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 15)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.startDraftFromUris(
                context = context,
                uris = uris,
                docType = pendingImportDocType,
                onReady = { navController.navigate(Routes.CROP_EDITOR) }
            )
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = currentRoute in setOf(Routes.HOME, Routes.FILES, Routes.TOOLS, Routes.ME)

    fun exportOrShareDoc(doc: ScannedDocument, shareImmediately: Boolean) {
        scope.launch {
            snackbarHostState.showSnackbar(context.getString(R.string.preparing_pdf))
            viewModel.generatePdfForDocument(doc)
                .onSuccess { file ->
                    if (shareImmediately) {
                        PdfExportHelper.sharePdfFile(context, file, doc.title)
                    } else {
                        navController.navigate(Routes.docDetailRoute(doc.id))
                    }
                }
                .onFailure { err ->
                    snackbarHostState.showSnackbar(
                        err.localizedMessage ?: context.getString(R.string.error_pdf_create_failed)
                    )
                }
        }
    }

    fun navigateTopLevel(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (showBottomBar) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    windowInsets = WindowInsets.navigationBars
                ) {
                    val items = listOf(
                        Triple(Routes.HOME, stringResource(R.string.nav_home), Icons.Rounded.Home to Icons.Outlined.Home),
                        Triple(Routes.FILES, stringResource(R.string.nav_files), Icons.Rounded.Description to Icons.Outlined.Description),
                        Triple(Routes.TOOLS, stringResource(R.string.nav_tools), Icons.Rounded.GridView to Icons.Outlined.GridView),
                        Triple(Routes.ME, stringResource(R.string.nav_me), Icons.Rounded.Person to Icons.Outlined.Person)
                    )
                    items.forEach { (route, label, icons) ->
                        val selected = currentRoute == route
                        NavigationBarItem(
                            selected = selected,
                            onClick = { navigateTopLevel(route) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) icons.first else icons.second,
                                    contentDescription = label
                                )
                            },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = EmeraldPrimary,
                                selectedTextColor = EmeraldPrimary,
                                indicatorColor = EmeraldPrimary.copy(alpha = 0.16f),
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            modifier = Modifier.testTag("nav_$route")
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = Routes.HOME,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                composable(Routes.HOME) {
                    HomeScreen(
                        documentsState = filteredDocsState,
                        searchQuery = searchQuery,
                        selectedIds = selectedDocIds,
                        isSyncing = isSyncing,
                        decodeThumbnail = viewModel::decodeDocThumbnail,
                        onSearchChange = viewModel::setSearchQuery,
                        onSyncNow = viewModel::triggerCloudSync,
                        onSmartScan = {
                            viewModel.clearDraft()
                            navController.navigate(Routes.cameraRoute(DocType.DOCUMENT))
                        },
                        onImportImages = {
                            pendingImportDocType = DocType.DOCUMENT
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onIdCardScan = {
                            viewModel.clearDraft()
                            navController.navigate(Routes.cameraRoute(DocType.ID_CARD))
                        },
                        onBatchScan = {
                            viewModel.clearDraft()
                            navController.navigate(Routes.cameraRoute(DocType.DOCUMENT))
                        },
                        onOpenToolsTab = { navigateTopLevel(Routes.TOOLS) },
                        onOpenFilesTab = { navigateTopLevel(Routes.FILES) },
                        onDocumentClick = { doc -> navController.navigate(Routes.docDetailRoute(doc.id)) },
                        onExportPdfClick = { doc -> exportOrShareDoc(doc, shareImmediately = false) },
                        onSharePdfClick = { doc -> exportOrShareDoc(doc, shareImmediately = true) },
                        onToggleSelect = viewModel::toggleDocumentSelection,
                        onClearSelection = viewModel::clearDocumentSelection,
                        onDeleteSelected = viewModel::deleteSelectedDocuments,
                        onMergeSelected = viewModel::mergeSelectedDocuments,
                        modifier = Modifier.padding(top = 0.dp)
                    )
                }

                composable(Routes.FILES) {
                    FilesScreen(
                        documentsState = filteredDocsState,
                        searchQuery = searchQuery,
                        selectedFolder = selectedFolder,
                        selectedIds = selectedDocIds,
                        decodeThumbnail = viewModel::decodeDocThumbnail,
                        onSearchChange = viewModel::setSearchQuery,
                        onFolderSelect = viewModel::setSelectedFolder,
                        onDocumentClick = { doc -> navController.navigate(Routes.docDetailRoute(doc.id)) },
                        onExportPdfClick = { doc -> exportOrShareDoc(doc, shareImmediately = false) },
                        onSharePdfClick = { doc -> exportOrShareDoc(doc, shareImmediately = true) },
                        onToggleSelect = viewModel::toggleDocumentSelection,
                        onClearSelection = viewModel::clearDocumentSelection,
                        onDeleteSelected = viewModel::deleteSelectedDocuments,
                        onMergeSelected = viewModel::mergeSelectedDocuments
                    )
                }

                composable(Routes.TOOLS) {
                    ToolsScreen(
                        onSmartScan = {
                            viewModel.clearDraft()
                            navController.navigate(Routes.cameraRoute(DocType.DOCUMENT))
                        },
                        onImportImagesToPdf = {
                            pendingImportDocType = DocType.DOCUMENT
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onIdCardScan = {
                            viewModel.clearDraft()
                            navController.navigate(Routes.cameraRoute(DocType.ID_CARD))
                        },
                        onBatchScan = {
                            viewModel.clearDraft()
                            navController.navigate(Routes.cameraRoute(DocType.DOCUMENT))
                        },
                        onOpenFilesForMerge = { navigateTopLevel(Routes.FILES) },
                        onSyncNow = viewModel::triggerCloudSync
                    )
                }

                composable(Routes.ME) {
                    MeScreen(
                        userDisplayName = userDisplayName,
                        userEmail = userEmail,
                        userSettings = userSettings,
                        documentsState = documentsState,
                        isSyncing = isSyncing,
                        onSyncNow = viewModel::triggerCloudSync,
                        onUpdatePreferences = viewModel::updatePreferences,
                        onSignOutClick = {
                            signOut(credentialManager = credentialManager, scope = scope)
                        }
                    )
                }

                composable(
                    route = Routes.CAMERA,
                    arguments = listOf(
                        navArgument("docType") { type = NavType.StringType },
                        navArgument("targetDocId") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("pageCount") {
                            type = NavType.IntType
                            defaultValue = 0
                        }
                    )
                ) { entry ->
                    val typeRaw = entry.arguments?.getString("docType")
                    val docType = DocType.fromRaw(typeRaw)
                    val targetDocId = entry.arguments?.getString("targetDocId")
                    val pageCount = entry.arguments?.getInt("pageCount") ?: 0

                    CameraScanScreen(
                        initialDocType = docType,
                        batchPageCount = draftState.items.size,
                        isProcessing = draftState.isProcessing,
                        onBack = { navController.popBackStack() },
                        onImageCaptured = { file, chosenType, isBatch ->
                            viewModel.startOrAppendDraftFromFile(
                                file = file,
                                docType = chosenType,
                                targetDocId = targetDocId,
                                existingPageCount = pageCount,
                                appendToDraft = isBatch,
                                onReady = {
                                    if (!isBatch) {
                                        navController.navigate(Routes.CROP_EDITOR) {
                                            popUpTo(Routes.HOME)
                                        }
                                    }
                                }
                            )
                        },
                        onGalleryImagesPicked = { uris, chosenType ->
                            viewModel.startDraftFromUris(
                                context = context,
                                uris = uris,
                                docType = chosenType,
                                targetDocId = targetDocId,
                                existingPageCount = pageCount,
                                onReady = {
                                    navController.navigate(Routes.CROP_EDITOR) {
                                        popUpTo(Routes.HOME)
                                    }
                                }
                            )
                        },
                        onFinishBatchToEditor = {
                            navController.navigate(Routes.CROP_EDITOR) {
                                popUpTo(Routes.HOME)
                            }
                        }
                    )
                }

                composable(Routes.CROP_EDITOR) {
                    CropEditorScreen(
                        draftState = draftState,
                        onBack = {
                            viewModel.clearDraft()
                            navController.popBackStack()
                        },
                        onCornersChange = viewModel::updateActiveCorners,
                        onAutoDetect = viewModel::autoRedetectActiveCorners,
                        onRotate = viewModel::rotateActiveItem,
                        onApplyCrop = viewModel::applyCropForActiveItem,
                        onSelectFilter = viewModel::setFilterForActiveItem,
                        onSelectPageIndex = viewModel::selectDraftIndex,
                        onAddMoreFromGallery = { uris ->
                            viewModel.startDraftFromUris(
                                context = context,
                                uris = uris,
                                docType = draftState.docType,
                                targetDocId = draftState.targetDocId,
                                existingPageCount = draftState.targetExistingPageCount,
                                appendToDraft = true,
                                onReady = {}
                            )
                        },
                        onSaveAndSync = { title, folder ->
                            viewModel.saveDraftAndSync(title, folder) { docId ->
                                navController.navigate(Routes.docDetailRoute(docId)) {
                                    popUpTo(Routes.HOME)
                                }
                            }
                        }
                    )
                }

                composable(
                    route = Routes.DOC_DETAIL,
                    arguments = listOf(navArgument("docId") { type = NavType.StringType })
                ) { entry ->
                    val docId = entry.arguments?.getString("docId") ?: return@composable
                    val allDocs = (documentsState as? UiState.Success)?.data ?: emptyList()
                    val doc = allDocs.firstOrNull { it.id == docId }

                    if (doc == null) {
                        if (documentsState is UiState.Success) {
                            LaunchedEffect(Unit) { navController.popBackStack() }
                        }
                    } else {
                        val pagesFlow = remember(docId) { viewModel.observePages(docId) }
                        val pagesState by pagesFlow.collectAsStateWithLifecycle(initialValue = UiState.Loading)

                        DocumentDetailScreen(
                            doc = doc,
                            pagesState = pagesState,
                            loadPageBitmap = viewModel::loadPageBitmap,
                            onGeneratePdf = { d -> viewModel.generatePdfForDocument(d) },
                            onBack = { navController.popBackStack() },
                            onAddPagesFromCamera = { currentCount ->
                                viewModel.clearDraft()
                                navController.navigate(
                                    Routes.cameraRoute(DocType.DOCUMENT, doc.id, currentCount)
                                )
                            },
                            onAddPagesFromGallery = { uris, currentCount ->
                                viewModel.startDraftFromUris(
                                    context = context,
                                    uris = uris,
                                    docType = DocType.DOCUMENT,
                                    targetDocId = doc.id,
                                    existingPageCount = currentCount,
                                    onReady = { navController.navigate(Routes.CROP_EDITOR) }
                                )
                            },
                            onRotatePage = { page -> viewModel.rotateAndSavePage(doc.id, page) },
                            onDeletePage = { page, all -> viewModel.deletePage(doc.id, page, all) },
                            onRenameDocument = { title, folder -> viewModel.renameDocument(doc.id, title, folder) },
                            onSaveNotes = { text -> viewModel.saveExtractedText(doc.id, text) },
                            onDeleteDocument = {
                                viewModel.deleteDocument(doc.id) {
                                    navController.popBackStack()
                                }
                            },
                            onShowMessage = { msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        )
                    }
                }
            }

            // Signature Floating Circular Emerald Camera FAB (matching CamScanner screenshot)
            if (showBottomBar) {
                FloatingActionButton(
                    onClick = {
                        viewModel.clearDraft()
                        navController.navigate(Routes.cameraRoute(DocType.DOCUMENT))
                    },
                    shape = CircleShape,
                    containerColor = EmeraldPrimary,
                    contentColor = Color(0xFF04211A),
                    elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 8.dp),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(innerPadding)
                        .padding(start = 20.dp, bottom = 18.dp)
                        .size(62.dp)
                        .testTag("camera_fab")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CameraAlt,
                        contentDescription = stringResource(R.string.smart_scan),
                        modifier = Modifier.size(30.dp)
                    )
                }
            }
        }
    }
}
