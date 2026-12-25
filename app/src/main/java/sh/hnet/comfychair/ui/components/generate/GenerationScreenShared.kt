package sh.hnet.comfychair.ui.components.generate

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import sh.hnet.comfychair.MediaViewerActivity
import sh.hnet.comfychair.R
import sh.hnet.comfychair.WorkflowEditorActivity
import sh.hnet.comfychair.gallery.GalleryItem
import sh.hnet.comfychair.repository.AlbumRepository
import sh.hnet.comfychair.storage.AppSettings
import sh.hnet.comfychair.ui.components.PromptLibraryDialog
import sh.hnet.comfychair.ui.components.PromptPresetDialog
import sh.hnet.comfychair.ui.components.shared.PromptPresetDropdown
import sh.hnet.comfychair.viewmodel.GenerationViewModel
import sh.hnet.comfychair.viewmodel.PromptPresetEvent
import sh.hnet.comfychair.viewmodel.PromptPresetUiState
import sh.hnet.comfychair.viewmodel.PromptPresetViewModel

/*
 * Pieces shared by the four generation screens (Text/Image to Image/Video).
 */

/** Prompt spell-check setting, re-read whenever the screen resumes (it can change in Settings). */
@Composable
fun rememberPromptSpellCheckEnabled(): Boolean {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var spellCheckEnabled by remember { mutableStateOf(AppSettings.isPromptSpellCheckEnabled(context)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                spellCheckEnabled = AppSettings.isPromptSpellCheckEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return spellCheckEnabled
}

/**
 * Whether the prompt card should fill the screen: the prompt is focused and the keyboard
 * is open (and not closing).
 */
@Composable
fun rememberExpandPrompt(promptFocused: Boolean): Boolean {
    val imeHeight = WindowInsets.ime.getBottom(LocalDensity.current)
    var prevImeHeight by remember { mutableStateOf(imeHeight) }
    SideEffect { prevImeHeight = imeHeight }
    return promptFocused && imeHeight > 0 && imeHeight >= prevImeHeight
}

/**
 * Prompt preset side effects: refresh presets when the screen resumes (catches external
 * changes from the Media Viewer) and handle preset events.
 */
@Composable
fun PromptPresetEffects(
    presetViewModel: PromptPresetViewModel,
    onPresetApplied: (String) -> Unit,
    onResetPrompt: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                presetViewModel.refreshPresets()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(Unit) {
        presetViewModel.events.collect { event ->
            when (event) {
                is PromptPresetEvent.PresetApplied -> {
                    onPresetApplied(event.prompt)
                }
                is PromptPresetEvent.ShowToast -> {
                    Toast.makeText(context, context.getString(event.messageResId), Toast.LENGTH_SHORT).show()
                }
                is PromptPresetEvent.MaxFavoritesReached -> {
                    Toast.makeText(context, context.getString(R.string.prompt_preset_max_favorites), Toast.LENGTH_SHORT).show()
                }
                is PromptPresetEvent.ResetPrompt -> {
                    onResetPrompt()
                }
            }
        }
    }
}

/** Preset (bookmark) button under the prompt. */
@Composable
fun PromptPresetButton(
    presetViewModel: PromptPresetViewModel,
    presetUiState: PromptPresetUiState,
    positivePrompt: String
) {
    PromptPresetDropdown(
        favorites = presetUiState.favorites,
        activePresetId = presetUiState.activePresetId,
        currentPromptIsEmpty = positivePrompt.isEmpty(),
        onPresetSelected = { presetViewModel.onPresetSelected(it) },
        onOpenLibrary = { presetViewModel.showLibrary() },
        onSaveCurrentPrompt = { presetViewModel.showSaveDialog(positivePrompt) },
        onResetPrompt = { presetViewModel.resetPrompt() }
    )
}

/** Prompt library dialog and preset save/edit dialog, shown when the preset state asks for them. */
@Composable
fun PromptPresetDialogs(
    presetViewModel: PromptPresetViewModel,
    presetUiState: PromptPresetUiState
) {
    // Prompt Library Dialog
    if (presetUiState.showLibrarySideSheet) {
        PromptLibraryDialog(
            presets = presetViewModel.getFilteredPresets(),
            availableTags = presetUiState.availableTags,
            searchQuery = presetUiState.searchQuery,
            selectedTags = presetUiState.selectedTags,
            filterFavoritesOnly = presetUiState.filterFavoritesOnly,
            activePresetId = presetUiState.activePresetId,
            onSearchQueryChange = { presetViewModel.onSearchQueryChange(it) },
            onTagToggle = { presetViewModel.onTagToggle(it) },
            onToggleFavoritesFilter = { presetViewModel.onToggleFavoritesFilter() },
            onPresetSelected = { presetViewModel.onPresetSelected(it) },
            onToggleFavorite = { presetViewModel.onToggleFavorite(it) },
            onEditPreset = { presetViewModel.showEditDialog(it) },
            onDuplicatePreset = { presetViewModel.onDuplicatePreset(it) },
            onDeletePreset = { presetViewModel.onDeletePreset(it) },
            onDismiss = { presetViewModel.dismissLibrary() }
        )
    }

    // Prompt Preset Save/Edit Dialog
    if (presetUiState.showSaveDialog) {
        PromptPresetDialog(
            editingPreset = presetUiState.editingPreset,
            currentPrompt = presetUiState.currentPromptForSave,
            existingTags = presetUiState.availableTags,
            isNameTaken = { name, excludeId -> presetViewModel.isNameTaken(name, excludeId) },
            onDismiss = { presetViewModel.dismissSaveDialog() },
            onSave = { name, prompt, tags -> presetViewModel.onSavePreset(name, prompt, tags) }
        )
    }
}

/**
 * Result of queueing a generation: new items go into the selected album; failures are toasted.
 */
fun handleGenerationResult(context: Context, success: Boolean, promptId: String?, errorMessage: String?) {
    // Images from this prompt go into the selected album
    if (success && promptId != null) AlbumRepository.addPromptToCurrent(promptId)
    if (!success) {
        Toast.makeText(
            context,
            errorMessage ?: context.getString(R.string.error_generation_failed),
            Toast.LENGTH_LONG
        ).show()
    }
}

/** Clears the server queue and toasts the result. */
fun clearQueueWithToast(context: Context, generationViewModel: GenerationViewModel) {
    generationViewModel.getClient()?.clearQueue { success ->
        val messageRes = if (success) R.string.msg_queue_cleared_success else R.string.error_queue_clear
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            Toast.makeText(context, context.getString(messageRes), Toast.LENGTH_SHORT).show()
        }
    }
}

/** Opens a gallery item (e.g. from the recent results strip) in the media viewer. */
fun openGalleryItemInViewer(context: Context, generationViewModel: GenerationViewModel, item: GalleryItem) {
    context.startActivity(
        MediaViewerActivity.createPreviewIntent(
            context = context,
            hostname = generationViewModel.getHostname(),
            port = generationViewModel.getPort(),
            bitmap = null,
            promptId = item.promptId,
            filename = item.filename,
            subfolder = item.subfolder,
            type = item.type
        )
    )
}

/** Opens the workflow editor for the given workflow (no-op when it is null). */
fun openWorkflowEditor(context: Context, workflowId: String?) {
    if (workflowId != null) {
        context.startActivity(WorkflowEditorActivity.createIntent(context, workflowId))
    }
}
