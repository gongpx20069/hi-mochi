package com.example.mochi_pet.platform.images

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.Observer
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.images.CameraFacing
import com.example.mochi_pet.core.images.CameraFailure
import com.example.mochi_pet.core.images.ImageNormalizer
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

data class CameraRequest(
    val id: String,
    val facing: CameraFacing,
    val automatic: Boolean,
    val awaitingPermission: Boolean = false,
)

class CameraRuntime(private val context: Context, private val images: ChatImageStore) {
    private val mutex = Mutex()
    private val mutableRequest = MutableStateFlow<CameraRequest?>(null)
    val request = mutableRequest.asStateFlow()
    private var completion: CompletableDeferred<ByteArray>? = null
    private var permissionResult: CompletableDeferred<Boolean>? = null
    private var serviceReady: CompletableDeferred<Unit>? = null
    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var capture: ImageCapture? = null
    private var taking = false
    private var allowed: suspend () -> Boolean = { true }
    private var foreground = false

    fun resumed() { foreground = true }
    fun paused() {
        foreground = false
        if (capture != null && mutableRequest.value?.automatic == false) cancel("Camera stopped because Mochi left the foreground.")
    }
    fun stopped() {
        if (mutableRequest.value?.automatic == false) cancel("Camera stopped because Mochi left the foreground.")
    }

    suspend fun capture(
        facing: CameraFacing,
        automatic: Boolean,
        isAllowed: suspend () -> Boolean = { true },
    ): ChatImage = withContext(Dispatchers.Main.immediate) {
        if (!mutex.tryLock()) throw CameraFailure(ToolErrorCode.CONFLICT, "The camera is already in use.")
        var serviceRequested = false
        var cameraLifecycle: LifecycleRegistry? = null
        try {
            if (!automatic) requireForeground()
            allowed = isAllowed
            if (!allowed()) throw CameraFailure(ToolErrorCode.PERMISSION_DENIED, "Camera Tool is disabled.")
            val permissionGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (!permissionGranted && !foreground) throw CameraFailure(
                ToolErrorCode.PERMISSION_DENIED, "Open Mochi to grant camera permission first.",
            )
            val result = CompletableDeferred<ByteArray>()
            completion = result
            permissionResult = CompletableDeferred()
            val pending = CameraRequest(UUID.randomUUID().toString(), facing, automatic, awaitingPermission = !permissionGranted)
            mutableRequest.value = pending
            val bytes = try {
                withTimeout(120_000) {
                    if (!permissionGranted && !requireNotNull(permissionResult).await()) {
                        throw CameraFailure(ToolErrorCode.PERMISSION_DENIED, "Camera permission is required.")
                    }
                    mutableRequest.value = pending.copy(awaitingPermission = false)
                    if (automatic) {
                        serviceReady = CompletableDeferred()
                        try {
                            ContextCompat.startForegroundService(context,
                                Intent(context, CameraCaptureService::class.java).putExtra(CameraCaptureService.REQUEST_ID, pending.id))
                            serviceRequested = true
                        } catch (_: SecurityException) {
                            throw CameraFailure(ToolErrorCode.PERMISSION_DENIED, "Android blocked camera access. Open Mochi and try again.")
                        } catch (_: IllegalStateException) {
                            throw CameraFailure(ToolErrorCode.PERMISSION_DENIED, "Android blocked camera service startup. Open Mochi and try again.")
                        }
                        withTimeout(10_000) { requireNotNull(serviceReady).await() }
                        val owner = object : LifecycleOwner {
                            override val lifecycle = LifecycleRegistry(this)
                        }
                        cameraLifecycle = owner.lifecycle
                        owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
                        owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
                        start(pending.id, null, owner)
                    }
                    result.await()
                }
            } catch (_: TimeoutCancellationException) {
                throw CameraFailure(ToolErrorCode.TIMEOUT, "Camera capture timed out.")
            }
            currentCoroutineContext().ensureActive()
            if (!automatic) requireForeground()
            unbind()
            images.save(bytes)
        } catch (_: IOException) {
            throw CameraFailure(ToolErrorCode.PROVIDER_ERROR, "The photo could not be saved. Check storage and try again.")
        } catch (_: IllegalArgumentException) {
            throw CameraFailure(ToolErrorCode.PROVIDER_ERROR, "Captured image could not be processed.")
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                unbind()
                cameraLifecycle?.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
                mutableRequest.value = null
                completion = null
                permissionResult = null
                serviceReady = null
                if (serviceRequested) context.stopService(Intent(context, CameraCaptureService::class.java))
                allowed = { true }
                mutex.unlock()
            }
        }
    }

    suspend fun start(id: String, view: PreviewView?, owner: LifecycleOwner) = withContext(Dispatchers.Main.immediate) {
        val pending = mutableRequest.value?.takeIf { it.id == id } ?: return@withContext
        if (completion?.isCompleted != false) return@withContext
        try {
            if (!pending.automatic) requireForeground()
            if (!allowed() || ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                throw CameraFailure(ToolErrorCode.PERMISSION_DENIED, "Camera permission is required.")
            }
            val future = ProcessCameraProvider.getInstance(context)
            val cameraProvider = suspendCancellableCoroutine { continuation ->
                future.addListener({
                    if (continuation.isActive) {
                        try { continuation.resume(future.get()) }
                        catch (error: java.util.concurrent.ExecutionException) { continuation.resumeWithException(error) }
                    }
                }, ContextCompat.getMainExecutor(context))
            }
            currentCoroutineContext().ensureActive()
            if (!pending.automatic) requireForeground()
            if (mutableRequest.value?.id != id || completion?.isCompleted != false) return@withContext
            val selector = if (pending.facing == CameraFacing.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            if (!cameraProvider.hasCamera(selector)) throw CameraFailure(ToolErrorCode.NOT_FOUND, "The requested camera is unavailable.")
            val nextPreview = view?.let { surface ->
                Preview.Builder().build().also { it.setSurfaceProvider(surface.surfaceProvider) }
            }
            val nextCapture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setTargetRotation(view?.display?.rotation ?: Surface.ROTATION_0).build()
            provider = cameraProvider
            preview = nextPreview
            capture = nextCapture
            cameraProvider.bindToLifecycle(owner, selector, *listOfNotNull(nextPreview, nextCapture).toTypedArray())
            if (view != null) withTimeout(10_000) {
                suspendCancellableCoroutine { continuation ->
                    val observer = object : Observer<PreviewView.StreamState> {
                        override fun onChanged(value: PreviewView.StreamState) {
                            if (value == PreviewView.StreamState.STREAMING && continuation.isActive) {
                                view.previewStreamState.removeObserver(this)
                                continuation.resume(Unit)
                            }
                        }
                    }
                    view.previewStreamState.observe(owner, observer)
                    continuation.invokeOnCancellation {
                        ContextCompat.getMainExecutor(context).execute { view.previewStreamState.removeObserver(observer) }
                    }
                }
            }
            if (pending.automatic) take(id)
        } catch (error: TimeoutCancellationException) {
            fail(id, CameraFailure(ToolErrorCode.TIMEOUT, "Camera preview did not become ready."))
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: CameraFailure) {
            fail(id, error)
        } catch (error: Exception) {
            android.util.Log.w("MochiCamera", "Camera start failed: ${error.javaClass.simpleName}")
            fail(id, CameraFailure(ToolErrorCode.PROVIDER_ERROR, "Camera could not start. Check camera availability."))
        }
    }

    suspend fun take(id: String) = withContext(Dispatchers.Main.immediate) {
        if (mutableRequest.value?.id != id || completion?.isCompleted != false || taking) return@withContext
        val camera = capture ?: return@withContext
        taking = true
        var temporary: File? = null
        try {
            if (mutableRequest.value?.automatic != true) requireForeground()
            if (!allowed()) throw CameraFailure(ToolErrorCode.PERMISSION_DENIED, "Camera Tool is disabled.")
            temporary = withContext(Dispatchers.IO) { File.createTempFile("mochi-capture-", ".jpg", context.cacheDir) }
            val file = temporary
            withTimeout(10_000) {
                suspendCancellableCoroutine { continuation ->
                    camera.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(),
                        ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                if (continuation.isActive) continuation.resume(Unit)
                                else if (file.exists() && !file.delete()) android.util.Log.w("MochiCamera", "Temporary photo cleanup failed.")
                            }
                            override fun onError(exception: ImageCaptureException) {
                                if (continuation.isActive) continuation.resumeWithException(exception)
                            }
                        })
                }
            }
            if (mutableRequest.value?.automatic != true) requireForeground()
            val bytes = withContext(Dispatchers.IO) { file.inputStream().use(ImageNormalizer::read) }
            if (mutableRequest.value?.id == id) completion?.complete(bytes)
        } catch (_: TimeoutCancellationException) {
            fail(id, CameraFailure(ToolErrorCode.TIMEOUT, "Camera capture timed out."))
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: CameraFailure) {
            fail(id, error)
        } catch (error: Exception) {
            android.util.Log.w("MochiCamera", "Capture failed: ${error.javaClass.simpleName}")
            fail(id, CameraFailure(ToolErrorCode.PROVIDER_ERROR, "Camera capture failed. Check camera and storage availability."))
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                temporary?.let { if (it.exists() && !it.delete()) android.util.Log.w("MochiCamera", "Temporary photo cleanup failed.") }
            }
        }
    }

    fun fail(id: String, error: CameraFailure) {
        if (mutableRequest.value?.id == id) {
            completion?.completeExceptionally(error)
            permissionResult?.completeExceptionally(error)
            serviceReady?.completeExceptionally(error)
        }
    }

    fun cancel(message: String = "Camera capture was cancelled.") {
        mutableRequest.value?.let { fail(it.id, CameraFailure(ToolErrorCode.CANCELLED, message)) }
        unbind()
    }

    fun permissionResult(id: String, granted: Boolean) {
        if (mutableRequest.value?.id == id) permissionResult?.complete(granted)
    }

    fun serviceStarted(id: String): Boolean {
        if (mutableRequest.value?.id != id || serviceReady == null || completion?.isCompleted != false) return false
        serviceReady?.complete(Unit)
        return true
    }

    fun serviceStopped(id: String) {
        if (mutableRequest.value?.id == id) {
            fail(id, CameraFailure(ToolErrorCode.PROVIDER_ERROR, "Android stopped the camera service."))
            unbind()
        }
    }

    fun cancelRequest(id: String) {
        if (mutableRequest.value?.id == id) cancel()
    }

    private fun unbind() {
        preview?.let { provider?.unbind(it) }
        capture?.let { provider?.unbind(it) }
        preview = null
        capture = null
        taking = false
    }

    private fun requireForeground() {
        if (!foreground || context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            throw CameraFailure(ToolErrorCode.PERMISSION_DENIED, "Camera requires Mochi in the unlocked foreground.")
        }
    }
}
