package com.example.mochi_pet.feature.home

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.mochi_pet.core.channels.ChannelDraft
import com.example.mochi_pet.core.channels.ChannelKind
import com.example.mochi_pet.core.channels.WeChatQrLogin
import com.example.mochi_pet.core.channels.WeChatQrStatus
import com.example.mochi_pet.platform.channels.ConversationRuntime
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

class ChannelsViewModel(private val runtime: ConversationRuntime) : ViewModel() {
    val connections = runtime.connections.connections
    val links = runtime.links
    val tasks = runtime.tasks
    private val activity = MutableStateFlow<Pair<Boolean, String?>>(false to null)
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val activityTasks = activity.flatMapLatest { (visible, connectionId) ->
        when {
            !visible -> flowOf(emptyList())
            connectionId == null -> tasks
            else -> runtime.store.connectionTasks(connectionId)
        }.catch { failure ->
            if (failure is CancellationException) throw failure
            mutableFeedback.value = "Could not load conversation tasks. Check local storage and reopen Mochi."
        }
    }
    val taskCards = combine(activityTasks, connections) { tasks, connections ->
        val names = connections.associate { it.id to it.name }
        tasks.filterNot { it.local }.map { task ->
            ConversationTaskChip(task.id, names[task.connectionId] ?: task.connectionName,
                task.status.name, task.delivery.name, task.error ?: task.step,
                connectionId = task.connectionId,
                deliveryPartsSent = task.deliveryPartsSent, deliveryPartsTotal = task.deliveryPartsTotal)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val runtimeError = runtime.error
    private val mutableSavedConnections = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val savedConnections = mutableSavedConnections.asSharedFlow()
    private val mutableFeedback = MutableStateFlow<String?>(null)
    val feedback = mutableFeedback.asStateFlow()
    private val mutableSaving = MutableStateFlow(false)
    val saving = mutableSaving.asStateFlow()
    private val mutableQr = MutableStateFlow<Bitmap?>(null)
    val qr = mutableQr.asStateFlow()
    private val mutableVerification = MutableStateFlow(false)
    val verification = mutableVerification.asStateFlow()
    private var verificationCode = ""
    private var loginJob: Job? = null

    fun showActivity(visible: Boolean, connectionId: String?) { activity.value = visible to connectionId }

    fun save(draft: ChannelDraft) = action("Could not save the channel. Check the fields and account identity.") {
        runtime.connections.save(draft)
        mutableFeedback.value = "Connection saved. Enable receipt when ready."
        mutableSavedConnections.emit(Unit)
    }

    fun setEnabled(id: String, enabled: Boolean) = action("Could not update this connection.") {
        runtime.connections.setEnabled(id, enabled)
    }

    fun remove(id: String) = action("Could not update this connection.") {
        runtime.connections.setEnabled(id, false)
        tasks.value.filter { it.connectionId == id && it.status in ConversationRuntime.unfinished }
            .forEach { runtime.cancel(it.id) }
        runtime.connections.delete(id)
    }

    fun cancelTask(id: String) = action("Could not cancel this task. Check its status.") { runtime.cancel(id) }
    fun retryDelivery(id: String) = action("Could not deliver this reply. Check the original conversation.") { runtime.retryDelivery(id) }

    fun setVerificationCode(value: String) { verificationCode = value }

    fun cancelLogin() {
        loginJob?.cancel()
        loginJob = null
        mutableQr.value = null
        mutableVerification.value = false
        verificationCode = ""
    }

    fun loginWeChat(name: String, existingId: String? = null) {
        if (mutableSaving.value) return
        cancelLogin()
        mutableSaving.value = true
        loginJob = viewModelScope.launch(Dispatchers.IO) {
            mutableFeedback.value = null
            try {
                require(name.isNotBlank())
                withTimeout(180_000) {
                    val login = WeChatQrLogin()
                    val code = login.requestQrCode()
                    require(code.imageContent.length in 1..4096) { "Invalid QR content" }
                    val bits = MultiFormatWriter().encode(code.imageContent, BarcodeFormat.QR_CODE, 512, 512)
                    mutableQr.value = createBitmap(512, 512).apply {
                        val pixels = IntArray(512 * 512) { index ->
                            if (bits[index % 512, index / 512]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
                        }
                        setPixels(pixels, 0, 512, 0, 0, 512, 512)
                    }
                    var complete = false
                    while (!complete) {
                        when (val result = login.pollQrCode(code, verificationCode)) {
                            is WeChatQrStatus.Confirmed -> {
                                currentCoroutineContext().ensureActive()
                                runtime.connections.save(ChannelDraft(
                                    id = existingId, name = name, kind = ChannelKind.WECHAT,
                                    appId = result.accountId, secret = result.credentials.secret,
                                    ownerId = result.ownerId, token = result.credentials.token,
                                    baseUrl = result.credentials.baseUrl,
                                ))
                                mutableFeedback.value = "Connection saved. Enable receipt when ready."
                                complete = true
                                mutableSavedConnections.emit(Unit)
                            }
                            is WeChatQrStatus.Pending -> Unit
                            WeChatQrStatus.RequiresVerification -> mutableVerification.value = true
                            WeChatQrStatus.Expired -> error("QR expired")
                            WeChatQrStatus.AlreadyBound -> error("Account already bound")
                        }
                        if (!complete) delay(2_000)
                    }
                }
            } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
                mutableFeedback.value = "Login expired. Start again."
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableFeedback.value = "WeChat login failed. Check account availability and try again."
                android.util.Log.w("MochiChannels", "Login failed: ${error.javaClass.simpleName}")
            } finally {
                mutableSaving.value = false
                mutableQr.value = null
                mutableVerification.value = false
                verificationCode = ""
            }
        }
    }

    private fun action(failure: String, block: suspend () -> Unit) {
        if (mutableSaving.value) return
        mutableSaving.value = true
        viewModelScope.launch(Dispatchers.IO) {
            mutableFeedback.value = null
            try { block() } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableFeedback.value = failure
                android.util.Log.w("MochiChannels", "Connection action failed: ${error.javaClass.simpleName}")
            } finally { mutableSaving.value = false }
        }
    }
}
