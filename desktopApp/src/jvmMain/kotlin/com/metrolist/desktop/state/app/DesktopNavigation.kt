package com.metrolist.desktop.state.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.shared.listentogether.ListenTogetherInvitation
import com.metrolist.shared.ui.navigation.Navigator
import com.metrolist.shared.ui.navigation.Screen

class ListenTogetherInvitationDelivery(
    val invitation: ListenTogetherInvitation,
)

object DesktopNavigation {
    var listenTogetherInvitation by mutableStateOf<ListenTogetherInvitationDelivery?>(null)

    // shortcut: Bridge legacy desktop state until shared screens accept Navigator directly.
    private var boundNavigator: Navigator? = null

    val navigator: Navigator
        get() = checkNotNull(boundNavigator) { "Desktop navigation is not bound" }

    fun bind(navigator: Navigator) {
        boundNavigator = navigator
    }

    fun unbind(navigator: Navigator) {
        if (boundNavigator === navigator) boundNavigator = null
    }

    fun navigate(route: Screen) {
        navigator.navigate(route)
    }

    fun openListenTogetherInvitation(invitation: ListenTogetherInvitation) {
        listenTogetherInvitation = ListenTogetherInvitationDelivery(invitation)
        navigate(Screen.ListenTogether)
    }

    fun goBack(): Boolean {
        val navigator = boundNavigator ?: return false
        return performNavigationBack(navigator.canGoBack, navigator::goBack)
    }
}

internal fun performNavigationBack(
    canGoBack: Boolean,
    onBack: () -> Unit,
): Boolean {
    if (!canGoBack) return false
    onBack()
    return true
}
