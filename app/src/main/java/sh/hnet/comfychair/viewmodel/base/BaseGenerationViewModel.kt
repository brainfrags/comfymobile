package sh.hnet.comfychair.viewmodel.base

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import sh.hnet.comfychair.ComfyUIClient
import sh.hnet.comfychair.R
import sh.hnet.comfychair.WorkflowManager
import sh.hnet.comfychair.connection.ConnectionFailure
import sh.hnet.comfychair.connection.ConnectionManager
import sh.hnet.comfychair.model.LoraSelection
import sh.hnet.comfychair.storage.WorkflowValuesStorage
import sh.hnet.comfychair.util.UuidUtils
import sh.hnet.comfychair.util.ValidationUtils
import sh.hnet.comfychair.viewmodel.GenerationViewModel
import kotlin.coroutines.suspendCoroutine

/**
 * Result of uploading an image to the server: the stored filename, or null on failure.
 */
data class ImageUploadResult(val filename: String?, val failureType: ConnectionFailure)

/**
 * Base ViewModel for generation screens (Text-to-Image, Image-to-Image, Text-to-Video, Image-to-Video).
 * Provides common state management, dependencies, and utility methods.
 *
 * @param UiState The UI state type for this ViewModel
 * @param Event The event type for this ViewModel
 */
abstract class BaseGenerationViewModel<UiState, Event> : ViewModel() {

    // State management - subclasses must provide initial state
    protected abstract val initialState: UiState

    protected val _uiState: MutableStateFlow<UiState> by lazy {
        MutableStateFlow(initialState)
    }
    val uiState: StateFlow<UiState> by lazy {
        _uiState.asStateFlow()
    }

    protected val _events = MutableSharedFlow<Event>()
    val events: SharedFlow<Event> = _events.asSharedFlow()

    // Common dependencies
    protected var applicationContext: Context? = null
        private set
    protected var comfyUIClient: ComfyUIClient? = null
        private set
    protected var workflowValuesStorage: WorkflowValuesStorage? = null
        private set

    // Reference to GenerationViewModel for event handling
    protected var generationViewModelRef: GenerationViewModel? = null

    // Track which promptId we've already cleared preview for (prevents duplicate clears on navigation)
    protected var lastClearedForPromptId: String? = null

    // Initialization flag
    private var isInitialized = false

    /**
     * Initialize the ViewModel with common dependencies.
     * Subclasses should override onInitialize() to perform their specific initialization.
     */
    fun initialize(context: Context, client: ComfyUIClient) {
        if (isInitialized) return

        applicationContext = context.applicationContext
        comfyUIClient = client
        WorkflowManager.ensureInitialized(context)
        workflowValuesStorage = WorkflowValuesStorage(context)

        onInitialize()
        isInitialized = true
    }

    /**
     * Called after common initialization is complete.
     * Subclasses should override this to perform their specific initialization
     * (e.g., loading workflows, restoring preferences, restoring last generated media).
     */
    protected abstract fun onInitialize()

    /**
     * Check if the current configuration is valid for generation.
     */
    abstract fun hasValidConfiguration(): Boolean

    /**
     * Validate model selection against available models.
     * Returns current if valid, otherwise defaults to first available.
     */
    protected fun validateModelSelection(current: String, available: List<String>): String {
        return ValidationUtils.validateModelSelection(current, available)
    }

    /**
     * [preferred] (a deferred or saved selection) if it is available,
     * otherwise [current] validated against [available].
     */
    protected fun resolveModel(preferred: String?, current: String, available: List<String>): String {
        return preferred?.takeIf { it in available } ?: validateModelSelection(current, available)
    }

    // LoRA chains

    /**
     * Apply [edit] to one LoRA chain of the UI state ([chainOf] reads it, [withChain] writes it).
     * Returns false and leaves the state untouched when [edit] returned the same chain (no change).
     */
    protected fun updateLoraChain(
        chainOf: (UiState) -> List<LoraSelection>,
        withChain: (UiState, List<LoraSelection>) -> UiState,
        edit: (UiState, List<LoraSelection>) -> List<LoraSelection>
    ): Boolean {
        val state = _uiState.value
        val chain = chainOf(state)
        val newChain = edit(state, chain)
        if (newChain === chain) return false
        _uiState.value = withChain(state, newChain)
        return true
    }

    // Generation events

    /**
     * Owner ID under which this ViewModel registers its generation event handler.
     */
    protected abstract val eventOwnerId: String

    /**
     * Stop listening for generation events.
     * Note: We keep the generationViewModelRef if generation is still running,
     * as the handler may still be called for completion events.
     */
    fun stopListening(generationViewModel: GenerationViewModel) {
        generationViewModel.unregisterEventHandler(eventOwnerId)
        // Only clear ref if no generation is active (handler was actually unregistered)
        // If generation is running, the handler is kept and needs the ref
        if (!generationViewModel.generationState.value.isGenerating) {
            if (generationViewModelRef == generationViewModel) {
                generationViewModelRef = null
            }
        }
    }

    /**
     * Toast text shown when the connection drops while a generation may still be running.
     */
    protected fun connectionLostMessage(): String {
        return applicationContext?.getString(R.string.msg_connection_lost_generation_may_continue)
            ?: "Connection lost. Will check for completion when reconnected."
    }

    // Image upload

    /**
     * Suspend until ConnectionManager.ensureConnection reports.
     * On failure the connection dialog has already been shown by ensureConnection.
     */
    protected suspend fun awaitConnection(context: Context): Boolean {
        return suspendCoroutine<Boolean> { cont ->
            ConnectionManager.ensureConnection(context) { success ->
                cont.resumeWith(Result.success(success))
            }
        }
    }

    /**
     * Encode [bitmap] as PNG bytes on the IO dispatcher.
     */
    protected suspend fun encodePng(bitmap: Bitmap): ByteArray {
        return withContext(Dispatchers.IO) {
            val outputStream = java.io.ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
            outputStream.toByteArray()
        }
    }

    /**
     * Upload PNG [bytes] to the server under a unique filename built from [prefix].
     */
    protected suspend fun uploadImageBytes(
        client: ComfyUIClient,
        bytes: ByteArray,
        prefix: String
    ): ImageUploadResult {
        return withContext(Dispatchers.IO) {
            suspendCoroutine<ImageUploadResult> { continuation ->
                client.uploadImage(bytes, UuidUtils.generateUniqueUploadFilename(prefix)) { success, filename, _, failureType ->
                    continuation.resumeWith(Result.success(ImageUploadResult(if (success) filename else null, failureType)))
                }
            }
        }
    }

    /**
     * For a stalled or unauthorized upload, show the connection dialog (instead of a toast).
     * Returns true if the dialog case applied.
     */
    protected fun showUploadFailureDialog(result: ImageUploadResult): Boolean {
        if (result.failureType != ConnectionFailure.STALLED &&
            result.failureType != ConnectionFailure.AUTHENTICATION) {
            return false
        }
        applicationContext?.let { ctx ->
            ConnectionManager.showConnectionAlert(ctx, result.failureType)
        }
        return true
    }
}
