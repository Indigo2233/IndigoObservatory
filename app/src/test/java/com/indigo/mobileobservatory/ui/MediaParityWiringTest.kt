package com.indigo.mobileobservatory.ui

import com.indigo.mobileobservatory.ui.screens.MediaPreviewAvailability
import com.indigo.mobileobservatory.ui.screens.mediaKindSupportsClientEdit
import com.indigo.mobileobservatory.ui.screens.previewAvailability
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaParityWiringTest {
    @Test
    fun parityResourcesExposeTheSameKeysInEnglishAndChinese() {
        val english = stringsFrom("remote-shared/src/commonMain/composeResources/values/media_parity.xml")
        val chinese = stringsFrom("remote-shared/src/commonMain/composeResources/values-zh/media_parity.xml")
        val englishDetail = stringsFrom("remote-shared/src/commonMain/composeResources/values/media_detail.xml")
        val chineseDetail = stringsFrom("remote-shared/src/commonMain/composeResources/values-zh/media_detail.xml")
        val englishLibrary = stringsFrom("remote-shared/src/commonMain/composeResources/values/media_library.xml")
        val chineseLibrary = stringsFrom("remote-shared/src/commonMain/composeResources/values-zh/media_library.xml")
        assertEquals(english.keys, chinese.keys)
        assertEquals(englishDetail.keys, chineseDetail.keys)
        assertEquals(englishLibrary.keys, chineseLibrary.keys)
        assertTrue(english.isNotEmpty())
        assertTrue(englishDetail.isNotEmpty())
        assertTrue(englishLibrary.isNotEmpty())
        listOf(
            "media_parity_play",
            "media_parity_pause",
            "media_parity_prev_frame",
            "media_parity_next_frame",
            "media_parity_rewind",
            "media_parity_forward",
            "media_parity_frame_counter",
            "media_parity_preview_timeout",
            "media_parity_preview_too_large",
            "media_parity_frame_preview_unavailable",
            "media_parity_edit_unavailable"
        ).forEach { key ->
            assertTrue("missing $key", english.getValue(key).isNotBlank())
            assertTrue("missing zh $key", chinese.getValue(key).isNotBlank())
            assertFalse("$key contains replacement character", chinese.getValue(key).contains('\uFFFD'))
        }
        listOf(
            "media_detail_rename_hint",
            "media_detail_fits_header",
            "media_detail_save_jpg",
            "media_detail_save_png",
            "media_detail_save_fit",
            "media_detail_white_balance",
            "media_detail_curve",
            "media_detail_recipe_save_leave",
            "media_detail_discard",
            "media_detail_linear_source",
            "media_detail_fit",
            "media_detail_one_to_one",
            "media_edit_action"
        ).forEach { key ->
            assertTrue("missing $key", englishDetail.getValue(key).isNotBlank())
            assertTrue("missing zh $key", chineseDetail.getValue(key).isNotBlank())
            assertFalse("$key contains replacement character", chineseDetail.getValue(key).contains('\uFFFD'))
        }
        listOf(
            "media_library_title",
            "media_category_photos",
            "media_category_results",
            "media_stack_action",
            "stack_planetary",
            "media_library_select_all",
            "media_library_clear_selection",
            "media_library_selected_count",
            "media_library_batch_export",
            "media_library_batch_working",
            "media_library_batch_failed",
            "media_library_batch_saved",
            "media_library_operation_partial",
            "media_library_move_selected",
            "media_library_empty_trash_confirm",
            "media_library_review_frames",
            "media_library_go_capture"
        ).forEach { key ->
            assertTrue("missing $key", englishLibrary.getValue(key).isNotBlank())
            assertTrue("missing zh $key", chineseLibrary.getValue(key).isNotBlank())
            assertFalse("$key contains replacement character", chineseLibrary.getValue(key).contains('\uFFFD'))
        }
        assertEquals("Media library", englishLibrary.getValue("media_library_title"))
        assertEquals("影像库", chineseLibrary.getValue("media_library_title"))
        assertEquals("Stacking results", englishLibrary.getValue("media_category_results"))
        assertEquals("叠加结果", chineseLibrary.getValue("media_category_results"))
        assertEquals("Stack", englishLibrary.getValue("media_stack_action"))
        assertEquals("叠加", chineseLibrary.getValue("media_stack_action"))
        assertEquals("Move %1\$d selected items to trash?", englishLibrary.getValue("media_library_move_selected"))
        assertEquals("将选中的 %1\$d 项移入回收站？", chineseLibrary.getValue("media_library_move_selected"))
    }

    @Test
    fun sharedDetailScreenDrivesPlaybackThroughHostPreviewFrames() {
        val detail = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryMediaDetailScreen.kt"
        )
        val player = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ObservatoryMediaPlayer.kt"
        )
        assertTrue(detail.contains("actions.media.previewFrame(item, target)"))
        assertTrue(detail.contains("actions.media.preview(item)"))
        assertTrue(detail.contains("media.canPreviewFrames"))
        assertTrue(detail.contains("preview?.frameCount"))
        assertTrue(detail.contains("preview?.frameIndex"))
        assertTrue(detail.contains("ObservatoryMediaPlayer("))
        assertTrue(detail.contains("previewAvailability(item.kind, item.sizeBytes, media.canPreviewFrames)"))
        assertTrue(detail.contains("media_parity_edit_unavailable"))
        assertTrue(detail.contains("onLocalEdit"))
        assertTrue(detail.contains("MediaProblem.TIMEOUT"))
        assertTrue(detail.contains("MediaDetailToolbar("))
        assertTrue(detail.contains("MediaDetailActionRow("))
        assertTrue(detail.contains("MediaDetailPreview("))
        assertTrue(detail.contains("MediaDetailEditPanel("))
        assertTrue(detail.contains("MediaDetailFitsDialog("))
        assertTrue(detail.contains("MediaDetailProblemNotice("))
        assertTrue(player.contains("Slider("))
        assertTrue(player.contains("media_parity_frame_counter"))
        assertTrue(player.contains("media-player-play"))
        assertTrue(player.contains("media-player-slider"))

        val compactPlayer = player.replace(Regex("\\s+"), " ")
        assertTrue(compactPlayer.contains("val currentOnTogglePlay by rememberUpdatedState(onTogglePlay)"))
        assertTrue(compactPlayer.contains("val currentOnSeek by rememberUpdatedState(onSeek)"))
        assertTrue(compactPlayer.contains("val currentOnStep by rememberUpdatedState(onStep)"))
        assertTrue(compactPlayer.contains("onValueChangeFinished = { dragging = false currentOnSeek("))
        assertTrue(compactPlayer.contains("val currentOnClick by rememberUpdatedState(onClick)"))
    }

    @Test
    fun sharedMediaDetailPreviewUsesBoundedPageHeight() {
        val detail = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryMediaDetailScreen.kt"
        )
        val frame = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ObservatoryWorkspaceFrame.kt"
        )
        val adapter = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/LocalMediaDetailAdapter.kt"
        )
        val remote = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceApp.kt"
        )

        assertTrue(detail.contains("SubcomposeLayout(modifier = modifier.fillMaxWidth())"))
        assertTrue(
            detail.contains("subcompose(if (landscapeLayout) \"landscape\" else \"portrait\")")
        )
        assertTrue(detail.contains("constraints.hasBoundedHeight"))
        assertTrue(detail.contains("Modifier.fillMaxWidth().weight(1f)"))
        assertTrue(detail.contains("Modifier.heightIn(max = editPanelMaxHeight)"))
        assertTrue(detail.contains("weight(1f, fill = false)"))
        assertTrue(detail.contains("media-detail-edit-panel"))
        assertTrue(detail.contains("MediaDetailPreviewAndEdit("))
        assertTrue(detail.contains("Modifier.fillMaxSize().onSizeChanged { surfaceSize = it }"))
        assertTrue(detail.contains("Column(Modifier.fillMaxWidth().onSizeChanged { headerSize = it })"))
        assertTrue(
            detail.contains(
                "val previewAndEditAvailable = measuredAvailable ?: (pageHeight - 160.dp).coerceAtLeast(0.dp)"
            )
        )
        assertTrue(detail.contains("val scrollable = available < DetailPreviewMinHeight ||"))
        assertTrue(detail.contains("available < DetailPreviewMinHeight + DetailEditPanelMinHeight"))
        assertTrue(detail.contains("Modifier.fillMaxSize().verticalScroll(rememberScrollState())"))
        assertTrue(detail.contains("Modifier.fillMaxWidth().height(DetailPreviewMinHeight)"))
        assertFalse(detail.contains("aspectRatio(if (ui.frameCount > 1 || imageContentSlot != null)"))
        assertTrue(detail.contains("media-detail-landscape"))
        assertTrue(detail.contains("media-detail-preview-pane"))
        assertTrue(detail.contains("media-detail-control-panel"))
        assertTrue(detail.contains("MediaDetailLandscapePanel("))
        assertTrue(detail.contains("DetailLandscapeMinWidth"))
        assertTrue(detail.contains("FlowRow("))
        assertTrue(detail.contains("wrap = true"))
        assertTrue(detail.contains("Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()))"))
        assertTrue(detail.contains("heightIn(max = DetailEditPanelPreferredMaxHeight)"))

        assertTrue(frame.contains("fun ObservatoryFullHeightPage("))
        assertTrue(adapter.contains("private fun localDetailModifier() = Modifier"))
        val localDetail = adapter
            .substringAfter("private fun localDetailModifier()")
            .substringBefore("@Composable")
        assertTrue(localDetail.contains("fillMaxSize()"))
        assertFalse(localDetail.contains("verticalScroll"))

        val playerRoute = remote
            .substringAfter("override fun player(")
            .substringBefore("override fun preparation(")
        assertTrue(playerRoute.contains("ObservatoryFullHeightPage"))
        assertTrue(playerRoute.contains("modifier = Modifier.fillMaxSize()"))
        assertFalse(playerRoute.contains("ObservatoryScrollablePage"))
    }

    @Test
    fun nativeAndRemoteMediaUseOneSharedDetailSurfaceAndLocalAdapters() {
        val player = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/PlayerScreen.kt"
        )
        val adapter = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/LocalMediaDetailAdapter.kt"
        )
        val workspace = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidMediaWorkspace.kt"
        )
        assertTrue(player.contains("LocalMediaDetailHost("))
        assertFalse(player.contains("ObservatoryMediaPlayer("))
        assertFalse(player.contains("private fun PlaybackView("))
        assertFalse(player.contains("private fun ImageViewScreen("))
        assertFalse(player.contains("MediaLeaseProgressDialog("))
        assertTrue(player.contains("detached: Boolean = false"))
        // Existing native rename lease checks stay intact for local files.
        assertTrue(player.contains("enabled = fileInfo.file.isFile && !exporting"))
        assertTrue(adapter.contains("ObservatoryMediaDetailScreen("))
        assertTrue(adapter.contains("ObservatoryMediaDetailActions"))
        assertTrue(adapter.contains("openMp4(context, fileInfo.file)"))
        assertTrue(adapter.contains("LocalImageDetailHost("))
        assertTrue(adapter.contains("LocalFrameDetailHost("))
        assertTrue(adapter.contains("LocalMp4DetailHost("))
        assertTrue(adapter.contains("MediaImageInspection("))
        assertTrue(adapter.contains("MediaImageShareButton("))
        assertTrue(adapter.contains("canDelete = !detached"))
        assertTrue(
            adapter.contains(
                "canPlateSolve = !detached && mediaKindSupportsPlateSolve(fileInfo.format)"
            )
        )
        assertTrue(workspace.contains("ObservatoryMediaScreen("))
        assertTrue(workspace.contains("AndroidMediaLibraryHost("))
        assertTrue(workspace.contains("val canEdit = !remoteActive"))
        assertTrue(workspace.contains("canEdit = canEdit"))
        assertTrue(workspace.contains("imageEdit = !remoteActive"))
        assertTrue(workspace.contains("postStackKinds = setOf(\"SER\", \"PSER\", \"FIT\", \"FITS\")"))
        assertTrue(workspace.contains("shareFiles(listOf(file))"))
        assertTrue(workspace.contains("onEditFile(file, nativeCategory)"))
        assertTrue(workspace.contains("mediaKindSupportsClientEdit(item.kind)"))
        assertTrue(player.contains("AndroidMediaLibraryHost("))
        assertFalse(player.contains("MediaFileBrowser("))
        assertFalse(player.contains("MediaBatchActions("))
        assertTrue(player.contains("onOpenLocal = { info, _ ->"))
        assertTrue(player.contains("onOpenRemote = { entry ->"))
        assertTrue(player.contains("openMp4Externally = true"))
        assertTrue(player.contains("onReviewFrames = { frameEditPath = it.absolutePath }"))
        assertTrue(player.contains("onNavigateUp ?: onBack"))
        assertTrue(player.contains("val remoteTransfers by"))
        assertTrue(player.contains("remoteClient?.downloadFile(entry)"))
        assertFalse(projectFile("app/src/main/java/com/indigo/mobileobservatory/ui/screens/MediaFileBrowser.kt").exists())
        assertFalse(projectFile("app/src/main/java/com/indigo/mobileobservatory/ui/screens/MediaBatchActions.kt").exists())
        assertTrue(projectFile("app/src/main/java/com/indigo/mobileobservatory/ui/screens/MediaLibraryComponents.kt").isFile)
        val shell = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/ObservatoryShell.kt"
        )
        assertTrue(shell.contains("playerEditFile"))
        assertTrue(shell.contains("playerStartInEdit"))
        assertTrue(shell.contains("onEditFile = { file, category ->"))
        assertTrue(shell.contains("onStartInEditConsumed"))
        assertTrue(player.contains("startInEdit: Boolean = false"))
        assertTrue(player.contains("onStartInEditConsumed: () -> Unit = {}"))
        assertTrue(adapter.contains("pendingInitialEdit"))
        assertTrue(adapter.contains("onStartInEditConsumed()"))
        assertTrue(
            adapter.contains(
                "if (pendingInitialEdit && preparedImage != null && sourceBitmap != null && !exporting)"
            )
        )
        assertTrue(adapter.contains("editing = true"))
    }

    @Test
    fun mediaWorkspaceActionsUseRealRoutesAndNeverSelfRecurse() {
        val workspace = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidMediaWorkspace.kt"
        ).replace(Regex("\\s+"), " ")
        assertFalse(workspace.contains("override fun share(item: ObservatoryMediaItem) = openItem(item)"))
        assertFalse(workspace.contains("override fun edit(item: ObservatoryMediaItem) = openItem(item)"))
        assertFalse(workspace.contains("override fun solarReconstruct(item: ObservatoryMediaItem) = plateSolve(item)"))
        assertTrue(workspace.contains("override fun share(item: ObservatoryMediaItem) {"))
        assertTrue(workspace.contains("override fun edit(item: ObservatoryMediaItem) {"))
        assertTrue(workspace.contains("override fun solarReconstruct(item: ObservatoryMediaItem) {"))
        assertTrue(workspace.contains("onEditFile(file, nativeCategory)"))
        assertTrue(workspace.contains("setOf(\"SER\", \"PSER\", \"FIT\", \"FITS\")"))
        assertTrue(workspace.contains("shareFiles(listOf(file))"))
        assertTrue(workspace.contains("onPostStackFile(File(item.id))"))
        assertTrue(workspace.contains("if (file.isFile && onPlateSolveFile != null) onPlateSolveFile(file)"))
        assertTrue(workspace.contains("if (remoteActive || !mediaItemSupportsPlateSolve(item)) return"))
        assertTrue(workspace.contains("onSolarScanFile?.invoke(File(item.id))"))

        val adapter = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/LocalMediaDetailAdapter.kt"
        ).replace(Regex("\\s+"), " ")
        val detail = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryMediaDetailScreen.kt"
        ).replace(Regex("\\s+"), " ")
        listOf(
            "override fun onBack() = onBack()",
            "override fun onDelete() = onDelete()",
            "override fun onBack() = closeThen(onBack)",
            "override fun onDelete() = closeThen(onDelete)",
            "override fun onOpenFullscreen() {}"
        ).forEach { unsafe ->
            assertFalse("unsafe callback binding: $unsafe", adapter.contains(unsafe))
        }
        assertTrue(adapter.contains("val leaveDetail: () -> Unit = onBack"))
        assertTrue(adapter.contains("val deleteDetail: () -> Unit = onDelete"))
        assertTrue(adapter.contains("val solveDetail: () -> Unit = onSolve"))
        assertTrue(adapter.contains("override fun onBack() = leaveDetail()"))
        assertTrue(adapter.contains("override fun onBack() = closeThen(leaveDetail)"))
        assertTrue(adapter.contains("override fun onPlateSolve() = solveDetail()"))
        assertTrue(adapter.contains("override fun onDelete() = deleteDetail()"))
        assertTrue(adapter.contains("override fun onDelete() = closeThen(deleteDetail)"))
        assertTrue(adapter.contains("canOpenFullscreen = false"))
        assertFalse(detail.contains("let(onOpenFullscreen)"))
        assertTrue(detail.contains("let(openFullscreen)"))
    }

    @Test
    fun androidMediaHostSharesListUiAndKeepsNativeBatchAndRemoteBoundaries() {
        val sharedList = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryMediaScreen.kt"
        )
        val host = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidMediaWorkspace.kt"
        )
        val player = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/PlayerScreen.kt"
        )
        assertTrue(sharedList.contains("combinedClickable("))
        assertTrue(sharedList.contains("LazyColumn("))
        assertTrue(sharedList.contains("itemsIndexed(shown, key = { _, item -> item.id })"))
        assertTrue(sharedList.contains("constraints.hasBoundedHeight"))
        assertTrue(sharedList.contains("mediaListState.scrollToItem(0)"))
        assertTrue(sharedList.contains("selectCategory(ObservatoryMediaCategory.TRASH)"))
        assertTrue(sharedList.contains("media-confirm-trash"))
        assertTrue(sharedList.contains("Res.string.media_stack_action"))
        assertTrue(sharedList.contains("Res.string.media_edit_action"))
        assertTrue(sharedList.contains("libraryActions.shareMany(selectedItems)"))
        assertTrue(sharedList.contains("libraryActions.exportMany(selectedItems)"))
        assertTrue(sharedList.contains("libraryActions.moveManyToTrash(items)"))
        assertTrue(sharedList.contains("libraryActions.restoreManyFromTrash(shown)"))
        assertTrue(sharedList.contains("libraryActions.deleteManyFromTrash(shown)"))
        assertTrue(sharedList.contains("Res.string.media_library_selected_count"))
        assertTrue(sharedList.contains("Res.string.media_library_batch_export"))
        assertTrue(sharedList.contains("Res.string.media_library_empty_trash_confirm"))
        assertTrue(sharedList.contains("Res.string.media_library_review_frames"))
        assertTrue(sharedList.contains("Res.string.observatory_media_solar"))
        assertTrue(sharedList.contains("media-batch-trash"))
        assertTrue(sharedList.contains("media-library-more"))
        assertTrue(host.contains("MediaLibrary.browse("))
        assertTrue(host.contains("MediaTrash.move("))
        assertTrue(host.contains("MediaTrash.restore("))
        assertTrue(host.contains("MediaTrash.delete("))
        assertTrue(host.contains("MediaRename.rename("))
        assertTrue(host.contains("MediaBatchViewModel"))
        assertTrue(host.contains("rememberMediaShareLauncher"))
        assertTrue(host.contains("ActivityResultContracts.OpenDocument()"))
        assertTrue(host.contains("ActivityResultContracts.CreateDocument(\"application/zip\")"))
        assertTrue(host.contains("client.importMedia(context, uri)"))
        assertTrue(host.contains("client.deleteRemoteFile(item.id)"))
        assertTrue(host.contains("client.restoreRemoteFile(item.id)"))
        assertTrue(host.contains("client.deleteRemoteTrashFile(item.id)"))
        assertTrue(host.contains("remoteState.isController"))
        assertTrue(host.contains("\"files.browse\" in remoteState.capabilities"))
        assertTrue(host.contains("\"files.import\" in remoteState.capabilities"))
        assertTrue(host.contains("\"plate.solve\" in remoteState.capabilities"))
        assertTrue(host.contains("val canEdit = !remoteActive"))
        assertTrue(host.contains("canOpenTrash = canTrash"))
        assertTrue(host.contains("listState = listState"))
        assertFalse(host.contains("verticalScroll(rememberScrollState())"))
        assertTrue(host.contains("onPostStack: (() -> Unit)? = null"))
        assertTrue(host.contains("onPostStack = onPostStack"))
        assertTrue(host.contains("onPlateSolve = onPlateSolve"))
        assertTrue(host.contains("if (remoteActive) return"))
        assertTrue(player.contains("AndroidMediaLibraryHost("))
        assertTrue(player.contains("val mediaListState = rememberLazyListState()"))
        assertTrue(player.contains("listState = mediaListState"))
        assertTrue(player.contains("pendingRemoteEntry"))
        assertTrue(player.contains("remoteClient?.downloadFile(entry)"))
    }

    @Test
    fun remoteEditorAdapterCachesOneCopyAndReleasesIt() {
        val adapter = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/RemoteMediaEditor.kt"
        )
        assertTrue(adapter.contains("fun RemoteMediaEditor("))
        assertTrue(adapter.contains("viewModel: CameraViewModel"))
        assertTrue(adapter.contains("controller: RemoteWorkspaceController"))
        assertTrue(adapter.contains("item: ObservatoryMediaItem"))
        assertTrue(adapter.contains("onBack: () -> Unit"))
        assertTrue(adapter.contains("cacheRemoteFile(item, directory)"))
        assertTrue(adapter.contains("detached = true"))
        assertTrue(adapter.contains("directory.deleteRecursively()"))
        assertTrue(adapter.contains("remoteState.canControl"))
        assertTrue(adapter.contains("media-share/remote-edit/"))
    }

    @Test
    fun editEntryPointsRejectUnsupportedKindsBeforeCreatingAnEditableCopy() {
        val list = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryMediaScreen.kt"
        ).replace(Regex("\\s+"), " ")
        assertTrue(
            list.contains(
                "canEdit = state.canControl && media.canEdit && mediaItemIsFile(item) && " +
                    "mediaKindSupportsClientEdit(item.kind)"
            )
        )
        assertTrue(
            list.contains(
                "if (canEdit && isFileEntry && mediaKindSupportsClientEdit(item.kind))"
            )
        )
        assertTrue(
            list.contains(
                "if (isFileEntry && mediaKindSupportsClientEdit(item.kind)) onEdit()"
            )
        )

        val detail = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryMediaDetailScreen.kt"
        ).replace(Regex("\\s+"), " ")
        assertTrue(
            detail.contains(
                "val editEntry = canControl && fileEntry && mediaKindSupportsClientEdit(item.kind) && " +
                    "(media.canEdit || onLocalEdit != null)"
            )
        )
        assertTrue(detail.contains("!ui.edit.inlineCapable && !ui.canEnterEdit"))

        val adapter = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/RemoteMediaEditor.kt"
        ).replace(Regex("\\s+"), " ")
        val guardIndex = adapter.indexOf("if (!mediaKindSupportsClientEdit(item.kind))")
        val unsupportedIndex = adapter.indexOf("RemoteMediaEditorUnsupported(item, onBack)")
        val downloadIndex = adapter.indexOf("RemoteMediaEditorDownload(viewModel, controller, item, onBack)")
        val cacheIndex = adapter.indexOf("cacheRemoteFile(item, directory)")
        assertTrue(guardIndex >= 0)
        assertTrue(unsupportedIndex > guardIndex)
        assertTrue(downloadIndex > unsupportedIndex)
        assertTrue(cacheIndex > downloadIndex)
        assertEquals(1, Regex("cacheRemoteFile\\(").findAll(adapter).count())
    }

    @Test
    fun sharedMediaRowsAndDetailGateSolveAndDirectoryFileActions() {
        val list = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryMediaScreen.kt"
        ).replace(Regex("\\s+"), " ")
        assertTrue(
            list.contains(
                "canPlateSolve = state.canControl && media.canPlateSolve && mediaItemSupportsPlateSolve(item)"
            )
        )
        assertTrue(
            list.contains(
                "canShare = state.canControl && media.canShare && mediaItemIsFile(item)"
            )
        )
        assertTrue(
            list.contains(
                "canDownload = state.canControl && media.canDownload && mediaItemIsFile(item)"
            )
        )
        assertTrue(list.contains("val canRename = canControl && canWrite && isFileEntry"))
        assertTrue(list.contains("if (canShare && isFileEntry)"))
        assertTrue(list.contains("if (canDownload && isFileEntry)"))
        assertTrue(list.contains("if (canPlateSolve && mediaItemSupportsPlateSolve(item))"))
        assertTrue(list.contains("if (mediaItemIsFile(item)) actions.media.share(item)"))
        // Directory-capable and batch operations remain available.
        assertTrue(list.contains("libraryActions.shareMany(selectedItems)"))
        assertTrue(list.contains("libraryActions.exportMany(selectedItems)"))
        assertTrue(list.contains("libraryActions.moveManyToTrash(items)"))
        assertFalse(list.contains("if (canShare && mediaItemIsFile(item)) libraryActions.shareMany"))

        val detail = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryMediaDetailScreen.kt"
        ).replace(Regex("\\s+"), " ")
        assertTrue(
            detail.contains(
                "val plateSolveAllowed = canControl && media.canPlateSolve && mediaItemSupportsPlateSolve(item)"
            )
        )
        assertTrue(
            detail.contains(
                "val shareAllowed = canControl && media.canShare && fileEntry"
            )
        )
        assertTrue(detail.contains("canPlateSolve = plateSolveAllowed"))
        assertTrue(detail.contains("canShare = shareAllowed"))
        assertTrue(
            detail.contains(
                "canRename = canControl && state.capabilities.filesWrite && fileEntry"
            )
        )
        assertTrue(detail.contains("if (ui.canPlateSolve && mediaItemSupportsPlateSolve(ui.item) && !ui.edit.active)"))
        assertTrue(detail.contains("if (ui.canShare && mediaItemIsFile(ui.item))"))
        assertTrue(detail.contains("val editVisible = fileEntry && (ui.edit.inlineCapable || ui.canEnterEdit)"))
        assertTrue(detail.contains("canPostStack = canControl && media.canPostStack &&"))
        assertTrue(detail.contains("if (ui.canControl && ui.canPostStack && !ui.edit.active)"))
        assertTrue(
            detail.contains(
                "val editingInline = mediaItemIsFile(item) && ui.edit.active && ui.edit.inlineCapable"
            )
        )

        val host = read(
            "app/src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidMediaWorkspace.kt"
        ).replace(Regex("\\s+"), " ")
        assertTrue(host.contains("MEDIA_FITS_SEQUENCE_SCOPE"))
        assertTrue(host.contains("mediaItemIsDirectory(item)"))
        assertTrue(host.contains("if (busy || stem.isBlank() || mediaItemIsDirectory(item)) return"))
        assertTrue(host.contains("if (remoteActive || mediaItemIsDirectory(item)) return"))
        assertTrue(host.contains("if (file.isFile && onPlateSolveFile != null) onPlateSolveFile(file)"))
    }

    @Test
    fun remoteMediaAllowsSingleItemTrashAndUsesNativeZoomBehavior() {
        val list = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryMediaScreen.kt"
        )
        assertTrue(list.contains("canTrash = canTrash"))
        assertFalse(list.contains("canTrash = extras.canBatchTrash && canTrash"))

        val detail = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/screens/ObservatoryMediaDetailScreen.kt"
        )
        assertTrue(detail.contains("ObservatoryZoomableImage("))
        assertTrue(detail.contains("ObservatoryImageZoomState"))
        assertTrue(detail.contains("inlineImageZoom.resetZoomIfTransformed()"))
        assertTrue(detail.contains("onDeleteRequested"))

        val remote = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceApp.kt"
        )
        val playerRoute = remote
            .substringAfter("override fun player(")
            .substringBefore("override fun preparation(")
        assertTrue(playerRoute.contains("controller.deleteFile(detailItem.id)"))
        assertTrue(playerRoute.contains("navigation.closePage()"))

        val zoom = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ObservatoryImageZoom.kt"
        )
        assertTrue(zoom.contains("fun oneToOne("))
        assertTrue(zoom.contains("fun applyGesture("))
        assertTrue(zoom.contains("fun toggleDoubleTap("))
        val viewer = read(
            "remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/ObservatoryFullscreenImageViewer.kt"
        )
        assertTrue(viewer.contains("fullscreen-image-fit"))
        assertTrue(viewer.contains("fullscreen-image-one-to-one"))
        assertTrue(viewer.contains("ObservatoryImageZoomMath.fitScale("))
    }

    @Test
    fun policyIsAvailableToTheAndroidModule() {
        assertEquals(
            MediaPreviewAvailability.READY,
            previewAvailability("MP4", 4L * 1024L * 1024L * 1024L, canPreviewFrames = true)
        )
        assertEquals(
            MediaPreviewAvailability.READY,
            previewAvailability("FTS", 4L * 1024L * 1024L * 1024L, canPreviewFrames = true)
        )
        listOf("JPG", "JPEG", "PNG", "FIT", "FITS", " fit ").forEach { kind ->
            assertTrue("$kind should support client editing", mediaKindSupportsClientEdit(kind))
        }
        listOf("FTS", "SER", "PSER", "MP4", "WEBP", "TXT", "").forEach { kind ->
            assertFalse("$kind must not support client editing", mediaKindSupportsClientEdit(kind))
        }
    }

    private fun stringsFrom(relative: String): Map<String, String> {
        val file = resolve(relative)
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        return buildMap {
            repeat(nodes.length) { index ->
                val node = nodes.item(index)
                put(node.attributes.getNamedItem("name").nodeValue, node.textContent)
            }
        }
    }

    private fun read(relative: String): String = resolve(relative).readText()

    private fun projectFile(relative: String): File {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "remote-shared/src/commonMain").isDirectory && File(it, "app/src/main").isDirectory }
        assertTrue("project root not found", root != null)
        return File(root!!, relative)
    }

    private fun resolve(relative: String): File {
        val candidates = listOf(File(relative), File("../$relative"), File("app/$relative"))
        val file = candidates.firstOrNull { it.isFile }
        assertTrue("missing $relative", file != null)
        return file!!
    }
}
