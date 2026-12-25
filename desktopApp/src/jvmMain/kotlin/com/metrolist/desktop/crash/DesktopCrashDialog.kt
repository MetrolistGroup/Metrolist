package com.metrolist.desktop.crash

import androidx.compose.ui.graphics.toArgb
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.app_name
import com.metrolist.shared.generated.resources.crash_imminent_message
import com.metrolist.shared.generated.resources.crash_imminent_title
import com.metrolist.shared.generated.resources.crash_let_it_crash
import com.metrolist.shared.generated.resources.crash_menu_reload
import com.metrolist.shared.generated.resources.crash_screenshot_description
import com.metrolist.shared.ui.crash.crashColorScheme
import com.metrolist.shared.ui.crash.isCrashScreenshotKey
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Frame
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.RenderingHints
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextArea
import javax.swing.KeyStroke
import androidx.compose.ui.graphics.Color as ComposeColor

private const val MESSAGE_WIDTH = 380

/**
 * Asks whether to reload or let the crash happen. It runs in the crashing process, where Compose may be what broke,
 * so it is drawn with Swing in the app's default colors.
 */
internal fun showDesktopCrashDialog(onVisible: () -> Boolean): DesktopCrashChoice {
    val colors = crashColorScheme(systemInDarkTheme())
    val surface = colors.surfaceContainerHigh.toAwt()
    var choice = DesktopCrashChoice.LET_IT_CRASH
    val dialog = JDialog(null as Frame?, crashLabel(Res.string.app_name), true)

    fun choose(selected: DesktopCrashChoice) {
        choice = selected
        dialog.dispose()
    }

    val message =
        JTextArea().apply {
            isEditable = false
            isFocusable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            font = Font(Font.SANS_SERIF, Font.PLAIN, 14)
            foreground = colors.onSurfaceVariant.toAwt()
        }

    fun showMessage(text: String) {
        message.preferredSize = null
        message.text = text
        message.setSize(MESSAGE_WIDTH, Short.MAX_VALUE.toInt())
        message.preferredSize = Dimension(MESSAGE_WIDTH, message.preferredSize.height)
        dialog.pack()
    }

    val title =
        JLabel(crashLabel(Res.string.crash_imminent_title)).apply {
            font = Font(Font.SANS_SERIF, Font.PLAIN, 22)
            foreground = colors.onSurface.toAwt()
        }
    val letItCrash =
        CrashDialogButton(crashLabel(Res.string.crash_let_it_crash), surface, colors.primary.toAwt()) {
            choose(DesktopCrashChoice.LET_IT_CRASH)
        }
    val reload =
        CrashDialogButton(crashLabel(Res.string.crash_menu_reload), colors.primary.toAwt(), colors.onPrimary.toAwt()) {
            choose(DesktopCrashChoice.RELOAD)
        }
    dialog.contentPane =
        JPanel(BorderLayout(0, 16)).apply {
            background = surface
            border = BorderFactory.createEmptyBorder(24, 24, 24, 24)
            add(title, BorderLayout.NORTH)
            add(message, BorderLayout.CENTER)
            add(
                JPanel(FlowLayout(FlowLayout.TRAILING, 8, 0)).apply {
                    isOpaque = false
                    add(letItCrash)
                    add(reload)
                },
                BorderLayout.SOUTH,
            )
        }
    dialog.isResizable = false
    dialog.rootPane.defaultButton = reload
    dialog.rootPane.registerKeyboardAction(
        { choose(DesktopCrashChoice.LET_IT_CRASH) },
        KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
        JComponent.WHEN_IN_FOCUSED_WINDOW,
    )
    dialog.addWindowListener(
        object : WindowAdapter() {
            override fun windowOpened(event: WindowEvent) {
                reload.requestFocusInWindow()
                if (!onVisible()) dialog.dispose()
            }

            override fun windowClosing(event: WindowEvent) = dialog.dispose()
        },
    )
    val keyboard = KeyboardFocusManager.getCurrentKeyboardFocusManager()
    val screenshots =
        KeyEventDispatcher { event ->
            if (isCrashScreenshotKey(event.id, event.keyCode, dialog.isFocused)) {
                showMessage(crashLabel(Res.string.crash_screenshot_description))
            }
            false
        }
    keyboard.addKeyEventDispatcher(screenshots)
    try {
        showMessage(crashLabel(Res.string.crash_imminent_message))
        dialog.setLocationRelativeTo(null)
        dialog.isVisible = true
        return choice
    } finally {
        keyboard.removeKeyEventDispatcher(screenshots)
        dialog.dispose()
    }
}

private fun ComposeColor.toAwt() = Color(toArgb())

private class CrashDialogButton(
    label: String,
    private val container: Color,
    content: Color,
    onClick: () -> Unit,
) : JButton(label) {
    init {
        font = Font(Font.SANS_SERIF, Font.BOLD, 14)
        foreground = content
        border = BorderFactory.createEmptyBorder(10, 24, 10, 24)
        isContentAreaFilled = false
        isFocusPainted = false
        isOpaque = false
        addActionListener { onClick() }
    }

    override fun paintComponent(graphics: Graphics) {
        val pen = graphics.create() as Graphics2D
        try {
            pen.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            pen.color = container
            pen.fillRoundRect(0, 0, width, height, height, height)
            if (model.isArmed || model.isRollover) {
                pen.color = Color(foreground.red, foreground.green, foreground.blue, if (model.isArmed) 40 else 20)
                pen.fillRoundRect(0, 0, width, height, height, height)
            }
            if (isFocusOwner) {
                pen.color = foreground
                pen.drawRoundRect(3, 3, width - 7, height - 7, height - 7, height - 7)
            }
        } finally {
            pen.dispose()
        }
        super.paintComponent(graphics)
    }
}
