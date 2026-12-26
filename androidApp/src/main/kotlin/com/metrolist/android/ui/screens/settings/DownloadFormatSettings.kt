package com.metrolist.android.ui.screens.settings

import androidx.compose.runtime.Composable
import com.metrolist.android.playback.AudioCacheManager
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.download_format
import com.metrolist.shared.generated.resources.download_format_aac_adts
import com.metrolist.shared.generated.resources.download_format_aac_adts_desc
import com.metrolist.shared.generated.resources.download_format_aac_m4a
import com.metrolist.shared.generated.resources.download_format_aac_m4a_desc
import com.metrolist.shared.generated.resources.download_format_auto
import com.metrolist.shared.generated.resources.download_format_auto_desc
import com.metrolist.shared.generated.resources.download_format_keep_original
import com.metrolist.shared.generated.resources.download_format_keep_original_desc
import com.metrolist.shared.generated.resources.download_format_keep_original_internal_desc
import com.metrolist.shared.generated.resources.download_format_mp3
import com.metrolist.shared.generated.resources.download_format_mp3_desc
import com.metrolist.shared.generated.resources.download_format_opus
import com.metrolist.shared.generated.resources.download_format_opus_desc
import com.metrolist.shared.generated.resources.download_format_usage
import com.metrolist.shared.generated.resources.download_format_use_for_playback
import com.metrolist.shared.generated.resources.download_format_use_for_playback_desc
import org.jetbrains.compose.resources.stringResource

/**
 * Download format and playback-usage selector rows for [StorageSettingsScreen].
 */
@Composable
internal fun DownloadFormatSettingsRows(
    downloadLocation: String,
    downloadExportFormat: String,
    downloadFormatCopyOnly: Boolean,
    onFormatSelected: (String) -> Unit,
    onCopyOnlySelected: (Boolean) -> Unit,
) {
    val normalizedFormat = AudioCacheManager.normalizeDownloadFormat(downloadExportFormat)
    val usesCustomDownloadFormat = normalizedFormat != AudioCacheManager.DOWNLOAD_FORMAT_AUTO
    SettingsSubScreenItemRow(
        item =
            listChooserSettingsItem(
                title = stringResource(Res.string.download_format),
                description =
                    when (normalizedFormat) {
                        AudioCacheManager.DOWNLOAD_FORMAT_MP3 -> stringResource(Res.string.download_format_mp3_desc)
                        AudioCacheManager.DOWNLOAD_FORMAT_AAC_ADTS -> stringResource(Res.string.download_format_aac_adts_desc)
                        AudioCacheManager.DOWNLOAD_FORMAT_AAC_M4A -> stringResource(Res.string.download_format_aac_m4a_desc)
                        AudioCacheManager.DOWNLOAD_FORMAT_OPUS -> stringResource(Res.string.download_format_opus_desc)
                        else -> stringResource(Res.string.download_format_auto_desc)
                    },
                options =
                    listOf(
                        AudioCacheManager.DOWNLOAD_FORMAT_AUTO,
                        AudioCacheManager.DOWNLOAD_FORMAT_MP3,
                        AudioCacheManager.DOWNLOAD_FORMAT_AAC_ADTS,
                        AudioCacheManager.DOWNLOAD_FORMAT_AAC_M4A,
                        AudioCacheManager.DOWNLOAD_FORMAT_OPUS,
                    ),
                selectedOption = normalizedFormat,
                optionToString = {
                    when (it) {
                        AudioCacheManager.DOWNLOAD_FORMAT_MP3 -> stringResource(Res.string.download_format_mp3)
                        AudioCacheManager.DOWNLOAD_FORMAT_AAC_ADTS -> stringResource(Res.string.download_format_aac_adts)
                        AudioCacheManager.DOWNLOAD_FORMAT_AAC_M4A -> stringResource(Res.string.download_format_aac_m4a)
                        AudioCacheManager.DOWNLOAD_FORMAT_OPUS -> stringResource(Res.string.download_format_opus)
                        else -> stringResource(Res.string.download_format_auto)
                    }
                },
                onOptionSelected = { format ->
                    onFormatSelected(AudioCacheManager.normalizeDownloadFormat(format))
                },
            ),
        isFirst = false,
        isLast = !usesCustomDownloadFormat,
    )
    if (usesCustomDownloadFormat) {
        SettingsSubScreenItemRow(
            item =
                listChooserSettingsItem(
                    title = stringResource(Res.string.download_format_usage),
                    description =
                        if (downloadFormatCopyOnly && downloadLocation == AudioCacheManager.LOCATION_INTERNAL) {
                            stringResource(Res.string.download_format_keep_original_internal_desc)
                        } else if (downloadFormatCopyOnly) {
                            stringResource(Res.string.download_format_keep_original_desc)
                        } else {
                            stringResource(Res.string.download_format_use_for_playback_desc)
                        },
                    options = listOf(true, false),
                    selectedOption = downloadFormatCopyOnly,
                    optionToString = {
                        stringResource(
                            if (it) {
                                Res.string.download_format_keep_original
                            } else {
                                Res.string.download_format_use_for_playback
                            },
                        )
                    },
                    onOptionSelected = onCopyOnlySelected,
                ),
            isFirst = false,
            isLast = true,
        )
    }
}
