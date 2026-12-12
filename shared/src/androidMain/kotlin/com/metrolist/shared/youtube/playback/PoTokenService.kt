package com.metrolist.shared.youtube.playback

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class PoTokenService : Service() {
    private val sessions = mutableMapOf<String, Session>()

    override fun onBind(intent: Intent): IBinder = Session().also { sessions[requireNotNull(intent.action)] = it }.messenger.binder

    override fun onUnbind(intent: Intent): Boolean {
        sessions.remove(intent.action)?.close()
        return false
    }

    override fun onDestroy() {
        sessions.values.forEach(Session::close)
        sessions.clear()
        super.onDestroy()
    }

    private inner class Session {
        private val scope = MainScope()
        private var minter: BotGuardPoTokenMinter? = null
        private var visitorData: String? = null
        private var cookie: String? = null
        private var playerRequestToken: String? = null
        private var busy = false
        val messenger = Messenger(Handler(Looper.getMainLooper(), ::handleMessage))

        private fun handleMessage(message: Message): Boolean {
            if (message.what != PoTokenIpc.MINT && message.what != PoTokenIpc.PREWARM) return false
            val isPrewarm = message.what == PoTokenIpc.PREWARM
            val replyTo = message.replyTo ?: return true
            val requestId = message.arg1
            val data = message.data
            val requestedVisitor = data.getString(PoTokenIpc.VISITOR_DATA) ?: return true
            val videoId = if (isPrewarm) null else data.getString(PoTokenIpc.VIDEO_ID) ?: return true

            fun reply(response: Bundle) {
                val _ =
                    runCatching {
                        replyTo.send(Message.obtain(null, PoTokenIpc.MINT, requestId, 0).apply { this.data = response })
                    }
            }
            if (busy) {
                reply(Bundle().apply { putString(PoTokenIpc.FAILURE_STAGE, "busy") })
                return true
            }
            busy = true
            scope.launch {
                val response = Bundle()
                var stage = "initialization"
                try {
                    val requestedCookie = data.getString(PoTokenIpc.COOKIE)
                    if (
                        minter?.let { it.isDead || it.isExpired } != false ||
                        visitorData != requestedVisitor || cookie != requestedCookie
                    ) {
                        minter?.close()
                        minter = null
                        playerRequestToken = null
                        visitorData = requestedVisitor
                        cookie = requestedCookie
                        minter = BotGuardPoTokenMinter.create(this@PoTokenService, requestedVisitor, requestedCookie, videoId)
                    }
                    val activeMinter = requireNotNull(minter)
                    stage = "session-token"
                    val sessionToken = playerRequestToken ?: activeMinter.generate(requestedVisitor).also { playerRequestToken = it }
                    response.putString(PoTokenIpc.PLAYER_TOKEN, sessionToken)
                    if (!isPrewarm) {
                        stage = "video-token"
                        val videoToken = activeMinter.generate(requireNotNull(videoId))
                        response.putString(PoTokenIpc.VIDEO_TOKEN, videoToken)
                    }
                    response.putString(PoTokenIpc.VISITOR_DATA, requestedVisitor)
                    response.putLong(PoTokenIpc.EXPIRES_AT, activeMinter.expiresAtMs)
                } catch (error: Exception) {
                    if (error is CancellationException && !scope.isActive) throw error
                    response.putString(PoTokenIpc.FAILURE_STAGE, stage)
                    resetMinter()
                } finally {
                    busy = false
                }
                reply(response)
            }
            return true
        }

        private fun resetMinter() {
            minter?.close()
            minter = null
            playerRequestToken = null
            visitorData = null
            cookie = null
        }

        fun close() {
            scope.cancel()
            resetMinter()
        }
    }
}

internal object PoTokenIpc {
    const val MINT = 1
    const val PREWARM = 2
    const val VIDEO_ID = "videoId"
    const val VISITOR_DATA = "visitorData"
    const val COOKIE = "cookie"
    const val PLAYER_TOKEN = "playerRequestToken"
    const val VIDEO_TOKEN = "streamingDataToken"
    const val EXPIRES_AT = "expiresAtMs"
    const val FAILURE_STAGE = "failureStage"
}
