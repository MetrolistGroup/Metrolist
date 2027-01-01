package com.metrolist.desktop.utils

import com.metrolist.shared.utils.OsUtil
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.ptr.ByteByReference
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.util.UUID
import java.lang.Long as JavaLong

private const val BRIDGE_WINDOW_CLASS = "NucleusMediaControlBridge"
private const val CONTROLS_CLASS = "Windows.Media.SystemMediaTransportControls"
private val CONTROLS_INTEROP_IID = UUID.fromString("ddb0472d-c911-4a1f-86d9-dc3d71a95f5a")
private val CONTROLS_IID = UUID.fromString("99fa3ff4-1742-42a6-902e-087d41f965ec")

// Virtual table slots. IInspectable takes the first six.
private const val RELEASE = 2
private const val INTEROP_GET_FOR_WINDOW = 6
private const val CONTROLS_GET_IS_ENABLED = 10

private const val APTTYPE_MTA = 1
private const val RO_INIT_MULTITHREADED = 1

// Join the MTA before Nucleus configures SMTC. Even a fresh worker can enter an STA
// during setup, and callbacks bound to that apartment stop working when it exits.
internal fun registerMediaControls(register: () -> Unit): Boolean {
    if (!OsUtil.isWindows) {
        register()
        return true
    }
    val combase = NativeLibrary.getInstance("combase")
    val result = combase.getFunction("RoInitialize").invokeInt(arrayOf(RO_INIT_MULTITHREADED))
    if (result < 0) {
        AppLogger.warning("SystemMediaManager", "Windows media controls failed to start: ${hresult("RoInitialize", result)}")
        return false
    }
    try {
        register()
        logWindowsMediaControlStatus(combase)
        return true
    } finally {
        combase.getFunction("RoUninitialize").invokeVoid(emptyArray())
    }
}

/**
 * Nucleus discards every Windows media control error, so repeat its setup calls and log the one that fails.
 * Call this on the thread that registered the media command callback, because it also checks that thread's COM apartment.
 */
private fun logWindowsMediaControlStatus(combase: NativeLibrary) {
    runCatching { windowsMediaControlFailure(combase) }
        .onSuccess { failure ->
            if (failure == null) {
                AppLogger.info("SystemMediaManager", "Windows media controls started")
            } else {
                AppLogger.warning("SystemMediaManager", "Windows media controls failed to start: $failure")
            }
        }.onFailure { AppLogger.warning("SystemMediaManager", "Unable to check the Windows media controls", it) }
}

private fun windowsMediaControlFailure(combase: NativeLibrary): String? {
    val window = findBridgeWindow() ?: return "the media control window is missing"
    val apartment = IntByReference()
    combase
        .getFunction("CoGetApartmentType")
        .invokeInt(arrayOf(apartment, IntByReference()))
        .let { if (it < 0) return hresult("CoGetApartmentType", it) }
    if (apartment.value != APTTYPE_MTA) return "the callback was registered in COM apartment type ${apartment.value}"
    val className = PointerByReference()
    combase
        .getFunction("WindowsCreateString")
        .invokeInt(arrayOf(WString(CONTROLS_CLASS), CONTROLS_CLASS.length, className))
        .let { if (it < 0) return hresult("WindowsCreateString", it) }
    try {
        val interop = PointerByReference()
        combase
            .getFunction("RoGetActivationFactory")
            .invokeInt(arrayOf(className.value, guid(CONTROLS_INTEROP_IID), interop))
            .let { if (it < 0) return hresult("RoGetActivationFactory", it) }
        try {
            val controls = PointerByReference()
            callCom(interop.value, INTEROP_GET_FOR_WINDOW, window, guid(CONTROLS_IID), controls)
                .let { if (it < 0) return hresult("GetForWindow", it) }
            try {
                val enabled = ByteByReference()
                callCom(controls.value, CONTROLS_GET_IS_ENABLED, enabled)
                    .let { if (it < 0) return hresult("IsEnabled", it) }
                return if (enabled.value.toInt() == 0) "the media controls are disabled" else null
            } finally {
                callCom(controls.value, RELEASE)
            }
        } finally {
            callCom(interop.value, RELEASE)
        }
    } finally {
        combase.getFunction("WindowsDeleteString").invokeInt(arrayOf(className.value))
    }
}

/** Other Nucleus apps use the same window class, so match the process too. */
private fun findBridgeWindow(): HWND? {
    val currentProcess = ProcessHandle.current().pid()
    return generateSequence(User32.INSTANCE.FindWindowEx(null, null, BRIDGE_WINDOW_CLASS, null)) {
        User32.INSTANCE.FindWindowEx(null, it, BRIDGE_WINDOW_CLASS, null)
    }.firstOrNull { window ->
        val process = IntByReference()
        User32.INSTANCE.GetWindowThreadProcessId(window, process)
        process.value.toUInt().toLong() == currentProcess
    }
}

private fun callCom(
    instance: Pointer,
    slot: Int,
    vararg arguments: Any,
): Int =
    Function
        .getFunction(instance.getPointer(0).getPointer(slot.toLong() * Native.POINTER_SIZE), Function.ALT_CONVENTION)
        .invokeInt(arrayOf(instance, *arguments))

private fun guid(id: UUID): Memory =
    Memory(16).apply {
        setInt(0, (id.mostSignificantBits ushr 32).toInt())
        setShort(4, (id.mostSignificantBits ushr 16).toShort())
        setShort(6, id.mostSignificantBits.toShort())
        setLong(8, JavaLong.reverseBytes(id.leastSignificantBits))
    }

private fun hresult(
    call: String,
    code: Int,
) = "$call returned 0x${code.toUInt().toString(16).padStart(8, '0')}"
