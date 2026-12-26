package com.metrolist.desktop.utils

internal enum class DesktopRenderBackend {
    AUTO,
    DIRECT3D,
    OPENGL,
    SOFTWARE,
    METAL,
}

internal fun desktopRenderBackends(
    osName: String = System.getProperty("os.name"),
    osArch: String = System.getProperty("os.arch"),
): List<DesktopRenderBackend> {
    val windows = osName.startsWith("Windows", ignoreCase = true)
    val mac = osName.startsWith("Mac", ignoreCase = true)
    val arm64 = osArch.equals("aarch64", ignoreCase = true) || osArch.equals("arm64", ignoreCase = true)
    return DesktopRenderBackend.entries.filter {
        when (it) {
            DesktopRenderBackend.DIRECT3D -> windows
            DesktopRenderBackend.OPENGL -> !windows || !arm64
            DesktopRenderBackend.METAL -> mac
            else -> true
        }
    }
}

// Skia's Direct3D 12 renderer reads empty blocks of uploaded textures as filled on Intel's Xe-LP integrated GPUs, which
// draws boxes around lyrics glyphs and the wavy seek bar.
private val direct3dArtifactAdapter = Regex("""Intel\(R\) (Iris\(R\) Xe|UHD) Graphics( 7\d\d)?""")

internal fun desktopRenderApiOverride(
    choice: String,
    osName: String,
    osArch: String,
    environment: String?,
    property: String?,
    primaryAdapterName: () -> String?,
): String? {
    if (environment != null || property != null) return null
    val backends = desktopRenderBackends(osName, osArch)
    val selected = backends.firstOrNull { it.name == choice } ?: DesktopRenderBackend.AUTO
    if (selected != DesktopRenderBackend.AUTO) return selected.name
    if (DesktopRenderBackend.DIRECT3D !in backends || DesktopRenderBackend.OPENGL !in backends) return null
    return DesktopRenderBackend.OPENGL.name.takeIf { primaryAdapterName()?.matches(direct3dArtifactAdapter) == true }
}
