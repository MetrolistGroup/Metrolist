package com.metrolist.shared.backup

import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.flow.MutableStateFlow

object DriveAccountConnectionState {
    val reauthorizationRequired = MutableStateFlow(false)
    val signInFailed = MutableStateFlow(false)
    val signInInProgress = MutableStateFlow(false)

    /**
     * Drive secrets live in a separate store from the public destination setting, so a lost or
     * reset secret store can leave GOOGLE_DRIVE selected without a session. A build can also omit
     * the broker URL. Reconcile both before a backup runs; otherwise every platform silently stops
     * backing up until the user intervenes.
     */
    fun normalizeAutoBackupDestination(driveBrokerConfigured: Boolean): Boolean {
        val settings = Settings.shared
        if (settings.credentialsPending) return false
        if (AutoBackupDestination.fromSetting(settings.autoBackupDestination) != AutoBackupDestination.GOOGLE_DRIVE) return false
        if (settings.driveBrokerSession.isNotBlank() && driveBrokerConfigured) return false
        settings.autoBackupDestination = AutoBackupDestination.LOCAL.name
        runCatching { settings.flush() }
            .onFailure { error -> Logger.w("DriveBackup", "Could not persist automatic backup destination", error) }
        return true
    }

    fun clearSignInFailure() {
        signInFailed.value = false
    }

    fun reportSignInFailure() {
        signInFailed.value = true
    }

    fun saveAccount(
        sessionToken: String,
        brokerUrl: String,
    ) {
        require(sessionToken.isNotBlank())
        val settings = Settings.shared
        settings.driveBrokerSession = sessionToken
        settings.driveBrokerIssuerUrl = brokerUrl.trimEnd('/')
        settings.flush()
    }

    fun requireBrokerIssuer(
        sessionToken: String,
        brokerUrl: String,
    ) {
        val settings = Settings.shared
        if (settings.driveBrokerSession == sessionToken && settings.driveBrokerIssuerUrl == brokerUrl.trimEnd('/')) return
        if (settings.driveBrokerSession == sessionToken) requireReauthorization(sessionToken)
        throw DriveReauthorizationRequiredException()
    }

    fun clearIfCurrent(sessionToken: String?): Boolean {
        if (sessionToken != null && (sessionToken.isBlank() || Settings.shared.driveBrokerSession != sessionToken)) return false
        clearAccount()
        return true
    }

    fun requireReauthorization(sessionToken: String): Boolean {
        if (!clearIfCurrent(sessionToken)) return false
        reauthorizationRequired.value = true
        return true
    }

    fun recordCleanupFailure() {
        val settings = Settings.shared
        settings.driveCleanupPending = true
        runCatching { settings.flush() }
            .onFailure { error -> Logger.w("DriveBackup", "Could not persist cleanup warning", error) }
    }

    fun clearCleanupFailure() {
        val settings = Settings.shared
        settings.driveCleanupPending = false
        runCatching { settings.flush() }
            .onFailure { error -> Logger.w("DriveBackup", "Could not clear cleanup warning", error) }
    }

    private fun clearAccount() {
        val settings = Settings.shared
        settings.driveBrokerSession = ""
        settings.driveBrokerIssuerUrl = ""
        signInFailed.value = false
        signInInProgress.value = false
        if (AutoBackupDestination.fromSetting(settings.autoBackupDestination) == AutoBackupDestination.GOOGLE_DRIVE) {
            settings.autoBackupDestination = AutoBackupDestination.LOCAL.name
        }
        settings.driveCleanupPending = false
        settings.flush()
    }
}
