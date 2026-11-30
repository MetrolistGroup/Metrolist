/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.utils

import java.io.File

object XdgUtils {
    fun getXdgDataHome(): File {
        val env = System.getenv("XDG_DATA_HOME")
        return if (env != null && File(env).isAbsolute) {
            File(env)
        } else {
            WindowsPortableMode.current()?.dataHome ?: File(System.getProperty("user.home"), ".local/share")
        }
    }

    fun getXdgCacheHome(): File {
        val env = System.getenv("XDG_CACHE_HOME")
        return if (env != null && File(env).isAbsolute) {
            File(env)
        } else {
            WindowsPortableMode.current()?.cacheHome ?: File(System.getProperty("user.home"), ".cache")
        }
    }

    fun getXdgStateHome(): File {
        val env = System.getenv("XDG_STATE_HOME")
        return if (env != null && File(env).isAbsolute) {
            File(env)
        } else {
            WindowsPortableMode.current()?.stateHome ?: File(System.getProperty("user.home"), ".local/state")
        }
    }

    fun getXdgConfigHome(): File {
        val env = System.getenv("XDG_CONFIG_HOME")
        return if (env != null && File(env).isAbsolute) {
            File(env)
        } else {
            WindowsPortableMode.current()?.configHome ?: File(System.getProperty("user.home"), ".config")
        }
    }
}
