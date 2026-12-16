package com.metrolist.android.ui.tv

import android.app.Dialog
import android.content.Context
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.metrolist.android.R
import com.metrolist.shared.ui.settings.SettingsChoice
import com.metrolist.shared.ui.settings.SettingsItemRegistration

/**
 * Dialogs for settings that the XML rows can edit directly. Each is a plain [Dialog] whose buttons and list
 * rows are focusable views, so Up, Down and Center work and Back dismisses. [onDismiss] runs for every way of
 * closing, which lets the caller put focus back on the row.
 */
internal object TvSettingsDialogs {
    fun choice(
        context: Context,
        title: String,
        choices: List<SettingsChoice>,
        selectedId: String?,
        onSelected: (String) -> Unit,
        onDismiss: () -> Unit,
    ): Dialog {
        val dialog = newDialog(context, onDismiss)
        val content = LayoutInflater.from(context).inflate(R.layout.tv_settings_choice_dialog, null)
        content.findViewById<TextView>(R.id.tv_settings_choice_title).text = title
        val list = content.findViewById<RecyclerView>(R.id.tv_settings_choice_list)
        val adapter =
            TvSettingsChoiceAdapter(choices, selectedId) { choice ->
                onSelected(choice.id)
                dialog.dismiss()
            }
        list.layoutManager = LinearLayoutManager(context)
        list.adapter = adapter
        dialog.setContentView(content)
        dialog.setOnShowListener {
            val selected = adapter.selectedPosition().coerceAtLeast(0)
            list.scrollToPosition(selected)
            list.post { list.findViewHolderForAdapterPosition(selected)?.itemView?.requestFocus() }
        }
        val metrics = context.resources.displayMetrics
        val maxListHeight = (metrics.heightPixels * MAX_LIST_HEIGHT_FRACTION).toInt()
        if (choices.size * CHOICE_ROW_DP * metrics.density > maxListHeight) list.layoutParams.height = maxListHeight
        return dialog
    }

    fun text(
        context: Context,
        item: SettingsItemRegistration,
        onDone: (String) -> Unit,
        onDismiss: () -> Unit,
    ): Dialog {
        val dialog = newDialog(context, onDismiss)
        val content = inflateDialog(context, item.title, null)
        val input = content.findViewById<EditText>(R.id.tv_settings_dialog_input)
        val error = content.findViewById<TextView>(R.id.tv_settings_dialog_error)
        val confirm = content.findViewById<TextView>(R.id.tv_settings_dialog_confirm)
        input.visibility = View.VISIBLE
        input.setText(item.textValue.orEmpty())
        input.setSelection(input.text.length)
        input.hint = item.textPlaceholder
        input.inputType =
            when {
                item.secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                item.multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else -> InputType.TYPE_CLASS_TEXT
            }
        if (!item.multiline) {
            input.setSingleLine()
            input.imeOptions = EditorInfo.IME_ACTION_DONE
        }

        fun validate() {
            val message = item.textError?.invoke(input.text.toString())
            error.text = message
            error.visibility = if (message == null) View.GONE else View.VISIBLE
            confirm.isEnabled = message == null
            confirm.alpha = if (message == null) 1f else DISABLED_ALPHA
        }

        fun submit() {
            if (!confirm.isEnabled) return
            onDone(input.text.toString())
            dialog.dismiss()
        }
        confirm.setText(R.string.done)
        confirm.setOnClickListener { submit() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) submit()
            actionId == EditorInfo.IME_ACTION_DONE
        }
        input.doAfterTextChanged { validate() }
        validate()
        content.findViewById<View>(R.id.tv_settings_dialog_cancel).setOnClickListener { dialog.dismiss() }
        dialog.setContentView(content)
        dialog.setOnShowListener { input.requestFocus() }
        return dialog
    }

    fun confirm(
        context: Context,
        title: String,
        message: String?,
        confirmLabel: String,
        onConfirm: () -> Unit,
        onDismiss: () -> Unit,
    ): Dialog {
        val dialog = newDialog(context, onDismiss)
        val content = inflateDialog(context, title, message)
        val confirm = content.findViewById<TextView>(R.id.tv_settings_dialog_confirm)
        confirm.text = confirmLabel
        confirm.setOnClickListener {
            onConfirm()
            dialog.dismiss()
        }
        content.findViewById<View>(R.id.tv_settings_dialog_cancel).setOnClickListener { dialog.dismiss() }
        dialog.setContentView(content)
        // Start on Cancel, so a stray Center press does not run a destructive action.
        dialog.setOnShowListener { content.findViewById<View>(R.id.tv_settings_dialog_cancel).requestFocus() }
        return dialog
    }

    private fun inflateDialog(
        context: Context,
        title: String,
        message: String?,
    ): View =
        LayoutInflater.from(context).inflate(R.layout.tv_settings_dialog, null).also { content ->
            content.findViewById<TextView>(R.id.tv_settings_dialog_title).text = title
            content.findViewById<TextView>(R.id.tv_settings_dialog_message).apply {
                text = message
                visibility = if (message.isNullOrBlank()) View.GONE else View.VISIBLE
            }
        }

    private fun newDialog(
        context: Context,
        onDismiss: () -> Unit,
    ) = Dialog(context, R.style.Theme_Metrolist_Tv_Dialog).apply {
        setOnDismissListener { onDismiss() }
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    private const val DISABLED_ALPHA = 0.45f
    private const val MAX_LIST_HEIGHT_FRACTION = 0.6f
    private const val CHOICE_ROW_DP = 64f
}
