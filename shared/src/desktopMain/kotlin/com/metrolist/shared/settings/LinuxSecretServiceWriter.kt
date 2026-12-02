@file:Suppress("ktlint:standard:function-naming")

package com.metrolist.shared.settings

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import java.lang.ref.Reference
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Properties
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal data class LinuxCredentialRecord(
    val payload: String,
    val modified: Long,
    val path: String,
) {
    val hasValues = Properties().apply { payload.byteInputStream().use { load(it) } }.isNotEmpty()
}

internal fun selectLinuxCredentialRecord(records: Collection<LinuxCredentialRecord>): LinuxCredentialRecord? =
    records.maxWithOrNull(compareBy<LinuxCredentialRecord> { it.hasValues }.thenBy { it.modified }.thenBy { it.path })

internal data class LinuxLockedCredentialItem(
    val modified: Long,
    val path: String,
)

internal fun <T> loadLinuxCredentialSecret(
    item: LinuxLockedCredentialItem,
    isLocked: Boolean,
    lockedItems: MutableCollection<LinuxLockedCredentialItem>,
    loadSecret: () -> T?,
): T? {
    val secret = if (isLocked) null else loadSecret()
    if (secret == null) lockedItems += item
    return secret
}

internal sealed interface LinuxCredentialSelection {
    data class Ready(
        val record: LinuxCredentialRecord?,
    ) : LinuxCredentialSelection

    data object Unlock : LinuxCredentialSelection

    data object Unreadable : LinuxCredentialSelection
}

internal fun resolveLinuxCredentialSelection(
    records: Collection<LinuxCredentialRecord>,
    lockedItems: Collection<LinuxLockedCredentialItem>,
    hasMatches: Boolean,
    unlockAttempted: Boolean,
): LinuxCredentialSelection {
    val record = selectLinuxCredentialRecord(records)
    val possiblyOutranked =
        lockedItems.any { item ->
            record == null || !record.hasValues || item.modified <= 0 || record.modified <= 0 ||
                item.modified > record.modified || (item.modified == record.modified && item.path > record.path)
        }
    return when {
        possiblyOutranked -> if (unlockAttempted) LinuxCredentialSelection.Unreadable else LinuxCredentialSelection.Unlock
        record == null && hasMatches -> LinuxCredentialSelection.Unreadable
        else -> LinuxCredentialSelection.Ready(record)
    }
}

internal fun parseLinuxCredentialRecord(
    payload: String?,
    modified: Long,
    path: String,
): LinuxCredentialRecord? =
    try {
        payload?.let { LinuxCredentialRecord(decodeLinuxCredentialPayload(it), modified, path) }
    } catch (_: IllegalArgumentException) {
        null
    }

// Some Secret Service providers keep only the first line of a secret, so the payload is stored as one Base64 line.
// The '#' prefix makes builds that predate this read the record as an empty properties file instead of a bogus key.
private const val SINGLE_LINE_PAYLOAD_PREFIX = "#metrolist-base64:"

internal fun encodeLinuxCredentialPayload(payload: String): String =
    SINGLE_LINE_PAYLOAD_PREFIX + Base64.getEncoder().encodeToString(payload.toByteArray(StandardCharsets.UTF_8))

internal fun decodeLinuxCredentialPayload(stored: String): String =
    if (stored.startsWith(SINGLE_LINE_PAYLOAD_PREFIX)) {
        String(Base64.getDecoder().decode(stored.removePrefix(SINGLE_LINE_PAYLOAD_PREFIX).trim()), StandardCharsets.UTF_8)
    } else {
        stored
    }

internal fun runLinuxCredentialCommand(
    command: List<String>,
    input: String,
): CredentialCommandResult {
    val operation = command.getOrNull(1)
    if (operation != "store" && operation != "lookup") return runCredentialCommand(command, input)
    // secret-tool accepts at most 8192 stdin bytes, even when it reports a successful store.
    return try {
        LinuxSecretServiceWriter.execute(command.drop(if (operation == "store") 3 else 2), if (operation == "store") input else null)
    } catch (error: LinkageError) {
        throw IllegalStateException("libsecret is unavailable", error)
    }
}

private object LinuxSecretServiceWriter {
    private const val SEARCH_ALL = 1 shl 1
    private const val SEARCH_UNLOCK = 1 shl 2
    private const val SEARCH_LOAD_SECRETS = 1 shl 3

    private fun interface BackendCallback : Callback {
        fun invoke(
            source: Pointer?,
            result: Pointer,
            userData: Pointer?,
        )
    }

    private interface Secret : Library {
        fun secret_backend_get(
            flags: Int,
            cancellable: Pointer,
            callback: BackendCallback,
            userData: Pointer?,
        )

        fun secret_backend_get_finish(
            result: Pointer,
            error: PointerByReference,
        ): Pointer?

        fun secret_service_get_type(): NativeLong

        fun secret_service_get_session_dbus_path(service: Pointer): String?

        fun secret_service_open_sync(
            type: NativeLong,
            busName: String?,
            flags: Int,
            cancellable: Pointer,
            error: PointerByReference,
        ): Pointer?

        fun secret_service_store_sync(
            service: Pointer,
            schema: Pointer?,
            attributes: Pointer,
            collection: String?,
            label: String,
            value: Pointer,
            cancellable: Pointer,
            error: PointerByReference,
        ): Int

        fun secret_password_lookupv_sync(
            schema: Pointer?,
            attributes: Pointer,
            cancellable: Pointer,
            error: PointerByReference,
        ): Pointer?

        fun secret_password_free(password: Pointer)

        fun secret_service_search_sync(
            service: Pointer?,
            schema: Pointer?,
            attributes: Pointer,
            flags: Int,
            cancellable: Pointer,
            error: PointerByReference,
        ): Pointer?

        fun secret_item_set_secret_sync(
            item: Pointer,
            value: Pointer,
            cancellable: Pointer,
            error: PointerByReference,
        ): Int

        fun secret_value_new(
            value: String,
            length: NativeLong,
            contentType: String,
        ): Pointer

        fun secret_value_unref(value: Pointer)

        fun secret_item_get_secret(item: Pointer): Pointer?

        fun secret_item_get_locked(item: Pointer): Int

        fun secret_item_get_modified(item: Pointer): Long

        fun secret_value_get_text(value: Pointer): String?

        fun secret_password_storev_sync(
            schema: Pointer?,
            attributes: Pointer,
            collection: String?,
            label: String,
            password: String,
            cancellable: Pointer,
            error: PointerByReference,
        ): Int
    }

    private interface Glib : Library {
        fun g_main_context_new(): Pointer

        fun g_main_context_push_thread_default(context: Pointer)

        fun g_main_context_pop_thread_default(context: Pointer)

        fun g_main_context_iteration(
            context: Pointer,
            mayBlock: Int,
        ): Int

        fun g_main_context_unref(context: Pointer)

        fun g_hash_table_new_full(
            hash: Pointer,
            equal: Pointer,
            freeKey: Pointer,
            freeValue: Pointer,
        ): Pointer

        fun g_hash_table_insert(
            table: Pointer,
            key: Pointer,
            value: Pointer,
        ): Int

        fun g_hash_table_unref(table: Pointer)

        fun g_strdup(value: String): Pointer

        fun g_free(value: Pointer)

        fun g_error_free(error: Pointer)

        fun g_list_free(list: Pointer)
    }

    private interface Gio : Library {
        fun g_cancellable_new(): Pointer

        fun g_cancellable_cancel(cancellable: Pointer)

        fun g_dbus_proxy_get_object_path(proxy: Pointer): String

        fun g_dbus_proxy_get_name_owner(proxy: Pointer): Pointer?

        fun g_dbus_proxy_get_connection(proxy: Pointer): Pointer

        fun g_dbus_connection_call(
            connection: Pointer,
            busName: String,
            path: String,
            interfaceName: String,
            method: String,
            parameters: Pointer?,
            replyType: Pointer?,
            flags: Int,
            timeoutMs: Int,
            cancellable: Pointer?,
            callback: Callback?,
            userData: Pointer?,
        )
    }

    private interface Gobject : Library {
        fun g_object_ref(value: Pointer): Pointer

        fun g_object_unref(value: Pointer)

        fun g_type_check_instance_is_a(
            instance: Pointer,
            type: NativeLong,
        ): Int
    }

    private val secret = Native.load("secret-1", Secret::class.java)
    private val glib = Native.load("glib-2.0", Glib::class.java)
    private val gio = Native.load("gio-2.0", Gio::class.java)
    private val gobject = Native.load("gobject-2.0", Gobject::class.java)
    private val glibFunctions = NativeLibrary.getInstance("glib-2.0")
    private val backendLock = Any()
    private var backend: Pointer? = null
    private var backendResolution: Future<Pointer?>? = null
    private val backendExecutor =
        Executors.newSingleThreadExecutor { task ->
            Thread(task, "DesktopCredentialBackend").apply { isDaemon = true }
        }
    private val timeouts =
        Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "DesktopCredentialTimeout").apply { isDaemon = true }
        }

    fun execute(
        attributes: List<String>,
        payload: String?,
    ): CredentialCommandResult {
        val deadline = credentialDeadlineNanos()
        check(deadline > System.nanoTime()) { "Credential service timed out" }
        val table =
            glib.g_hash_table_new_full(
                glibFunctions.getFunction("g_str_hash"),
                glibFunctions.getFunction("g_str_equal"),
                glibFunctions.getFunction("g_free"),
                glibFunctions.getFunction("g_free"),
            )
        val cancellable = gio.g_cancellable_new()
        val cancellationLock = Any()
        var finished = false
        val timeout =
            timeouts.schedule(
                { synchronized(cancellationLock) { if (!finished) gio.g_cancellable_cancel(cancellable) } },
                (deadline - System.nanoTime()).coerceAtLeast(0L),
                TimeUnit.NANOSECONDS,
            )
        val error = PointerByReference()
        var items: Pointer? = null
        val itemPointers = mutableListOf<Pointer>()
        var value: Pointer? = null
        var service: Pointer? = null
        var serviceOwner: String? = null
        return try {
            attributes.chunked(2).forEach { (key, value) ->
                glib.g_hash_table_insert(table, glib.g_strdup(key), glib.g_strdup(value))
            }
            val selectedBackend =
                loadBackend(cancellable, deadline) ?: return CredentialCommandResult(1, "", "Credential backend is unavailable")
            // Flatpak's portal can select an encrypted file backend instead of the host Secret Service.
            if (gobject.g_type_check_instance_is_a(selectedBackend, secret.secret_service_get_type()) == 0) {
                return executePassword(table, payload, cancellable, error)
            }
            // A fresh proxy avoids keeping a session from a keyring daemon that has restarted.
            val currentService =
                secret.secret_service_open_sync(secret.secret_service_get_type(), null, 0, cancellable, error)
                    ?: return CredentialCommandResult(1, "", "Credential service is unavailable")
            service = currentService
            serviceOwner =
                gio.g_dbus_proxy_get_name_owner(currentService)?.let { owner ->
                    try {
                        owner.getString(0, StandardCharsets.UTF_8.name())
                    } finally {
                        glib.g_free(owner)
                    }
                }
            var readable = emptyMap<LinuxCredentialRecord, Pointer>()
            var selection: LinuxCredentialSelection = LinuxCredentialSelection.Unreadable
            for (flags in listOf(SEARCH_ALL or SEARCH_LOAD_SECRETS, SEARCH_ALL or SEARCH_UNLOCK or SEARCH_LOAD_SECRETS)) {
                itemPointers.forEach(gobject::g_object_unref)
                itemPointers.clear()
                items?.let(glib::g_list_free)
                items = null
                items = secret.secret_service_search_sync(currentService, null, table, flags, cancellable, error)
                var node = items
                while (node != null) {
                    itemPointers += node.getPointer(0)
                    node = node.getPointer(Native.POINTER_SIZE.toLong())
                }
                if (error.value != null) return CredentialCommandResult(1, "", "")
                val lockedItems = mutableListOf<LinuxLockedCredentialItem>()
                readable =
                    itemPointers
                        .mapNotNull { pointer ->
                            val modified = secret.secret_item_get_modified(pointer)
                            val path = gio.g_dbus_proxy_get_object_path(pointer)
                            val stored =
                                loadLinuxCredentialSecret(
                                    LinuxLockedCredentialItem(modified, path),
                                    secret.secret_item_get_locked(pointer) != 0,
                                    lockedItems,
                                ) { secret.secret_item_get_secret(pointer) } ?: return@mapNotNull null
                            try {
                                val record =
                                    parseLinuxCredentialRecord(
                                        secret.secret_value_get_text(stored),
                                        modified,
                                        path,
                                    ) ?: return@mapNotNull null
                                record to pointer
                            } finally {
                                secret.secret_value_unref(stored)
                            }
                        }.toMap()
                selection =
                    resolveLinuxCredentialSelection(
                        readable.keys,
                        lockedItems,
                        itemPointers.isNotEmpty(),
                        flags and SEARCH_UNLOCK != 0,
                    )
                if (selection != LinuxCredentialSelection.Unlock) break
            }
            val record =
                when (val resolved = selection) {
                    is LinuxCredentialSelection.Ready -> resolved.record
                    else -> return CredentialCommandResult(1, "", "Credential items are unreadable")
                }
            if (payload == null) return CredentialCommandResult(if (record == null) 1 else 0, record?.payload.orEmpty(), "")
            val encoded = encodeLinuxCredentialPayload(payload)
            val replacement = secret.secret_value_new(encoded, NativeLong(-1), "text/plain")
            value = replacement
            val saved =
                if (record != null) {
                    secret.secret_item_set_secret_sync(readable.getValue(record), replacement, cancellable, error)
                } else {
                    secret.secret_service_store_sync(
                        currentService,
                        null,
                        table,
                        null,
                        "Metrolist Desktop Secrets",
                        replacement,
                        cancellable,
                        error,
                    )
                }
            CredentialCommandResult(if (saved != 0) 0 else 1, "", "")
        } finally {
            value?.let(secret::secret_value_unref)
            itemPointers.forEach(gobject::g_object_unref)
            items?.let(glib::g_list_free)
            error.value?.let(glib::g_error_free)
            synchronized(cancellationLock) {
                finished = true
                timeout.cancel(false)
                gobject.g_object_unref(cancellable)
            }
            glib.g_hash_table_unref(table)
            service?.let { currentService ->
                try {
                    serviceOwner?.let { closeSession(currentService, it, deadline) }
                } finally {
                    gobject.g_object_unref(currentService)
                }
            }
        }
    }

    private fun loadBackend(
        cancellable: Pointer,
        deadline: Long,
    ): Pointer? {
        val pending =
            synchronized(backendLock) {
                backend?.let { return it }
                backendResolution?.takeUnless { it.isDone }
                    ?: run {
                        val retained = gobject.g_object_ref(cancellable)
                        backendExecutor
                            .submit<Pointer?> {
                                try {
                                    resolveBackend(retained).also { resolved ->
                                        synchronized(backendLock) { backend = resolved }
                                    }
                                } finally {
                                    gobject.g_object_unref(retained)
                                }
                            }.also { backendResolution = it }
                    }
            }
        return try {
            pending.get((deadline - System.nanoTime()).coerceAtLeast(0L), TimeUnit.NANOSECONDS)
        } catch (_: TimeoutException) {
            gio.g_cancellable_cancel(cancellable)
            null
        } catch (_: InterruptedException) {
            gio.g_cancellable_cancel(cancellable)
            Thread.currentThread().interrupt()
            null
        } catch (error: ExecutionException) {
            throw error.cause ?: error
        }
    }

    private fun resolveBackend(cancellable: Pointer): Pointer? {
        // Portal version discovery inside secret_backend_get ignores GCancellable.
        val error = PointerByReference()
        val context = glib.g_main_context_new()
        var result: Pointer? = null
        val callback = BackendCallback { _, value, _ -> result = gobject.g_object_ref(value) }
        glib.g_main_context_push_thread_default(context)
        try {
            secret.secret_backend_get(0, cancellable, callback, null)
            while (result == null) glib.g_main_context_iteration(context, 1)
            // Keep libsecret's cached backend alive across retries after a service failure.
            return secret.secret_backend_get_finish(requireNotNull(result), error)
        } finally {
            Reference.reachabilityFence(callback)
            result?.let(gobject::g_object_unref)
            glib.g_main_context_pop_thread_default(context)
            glib.g_main_context_unref(context)
            error.value?.let(glib::g_error_free)
        }
    }

    private fun closeSession(
        service: Pointer,
        owner: String,
        deadline: Long,
    ) {
        val path = secret.secret_service_get_session_dbus_path(service) ?: return
        // A null callback sends Close without waiting for a reply or extending the caller's deadline.
        gio.g_dbus_connection_call(
            gio.g_dbus_proxy_get_connection(service),
            owner,
            path,
            "org.freedesktop.Secret.Session",
            "Close",
            null,
            null,
            0,
            TimeUnit.NANOSECONDS
                .toMillis((deadline - System.nanoTime()).coerceAtLeast(0L))
                .coerceIn(1L, Int.MAX_VALUE.toLong())
                .toInt(),
            null,
            null,
            null,
        )
    }

    private fun executePassword(
        attributes: Pointer,
        payload: String?,
        cancellable: Pointer,
        error: PointerByReference,
    ): CredentialCommandResult {
        if (payload != null) {
            val saved =
                secret.secret_password_storev_sync(
                    null,
                    attributes,
                    null,
                    "Metrolist Desktop Secrets",
                    encodeLinuxCredentialPayload(payload),
                    cancellable,
                    error,
                )
            return CredentialCommandResult(if (saved != 0) 0 else 1, "", "")
        }
        val password = secret.secret_password_lookupv_sync(null, attributes, cancellable, error)
        return try {
            if (error.value != null) {
                CredentialCommandResult(1, "", "Credential backend lookup failed")
            } else {
                // A successful backend lookup also confirms absence without querying a different store.
                CredentialCommandResult(
                    0,
                    password?.getString(0, StandardCharsets.UTF_8.name())?.let(::decodeLinuxCredentialPayload).orEmpty(),
                    "",
                )
            }
        } finally {
            password?.let(secret::secret_password_free)
        }
    }
}
