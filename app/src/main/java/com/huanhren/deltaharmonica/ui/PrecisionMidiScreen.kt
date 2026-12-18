package com.huanhren.deltaharmonica.ui

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.huanhren.deltaharmonica.R
import com.huanhren.deltaharmonica.online.PrecisionMidiCatalog
import com.huanhren.deltaharmonica.ui.theme.PrimaryButton
import com.huanhren.deltaharmonica.ui.theme.ProductCard
import com.huanhren.deltaharmonica.ui.theme.SecondaryAction
import com.huanhren.deltaharmonica.ui.theme.SectionTitle
import com.huanhren.deltaharmonica.ui.theme.Spacing
import com.huanhren.deltaharmonica.ui.theme.SupportingText
import top.yukonga.miuix.kmp.basic.Text

internal const val PRECISION_MIDI_ROUTE = "precision-midi-library"

@Composable
internal fun PrecisionMidiScreen(
    onBack: () -> Unit,
    onImport: () -> Unit,
    launchExternal: ((String) -> Unit)? = null,
) {
    val uriHandler = LocalUriHandler.current
    var browserUnavailable by rememberSaveable { mutableStateOf(false) }
    fun open(url: String) {
        browserUnavailable = false
        try {
            if (launchExternal == null) uriHandler.openUri(url) else launchExternal(url)
        } catch (_: ActivityNotFoundException) {
            browserUnavailable = true
        } catch (_: IllegalArgumentException) {
            browserUnavailable = true
        } catch (_: SecurityException) {
            browserUnavailable = true
        }
    }

    OnlinePage(title = stringResource(R.string.precision_midi_title), onBack = onBack) { page, padding ->
        LazyColumn(
            modifier = page.testTag("precision-midi/library"),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            item(key = "browse") {
                ProductCard {
                    SectionTitle(stringResource(R.string.precision_midi_browse_title))
                    SupportingText(stringResource(R.string.precision_midi_browse_detail))
                    PrimaryButton(
                        stringResource(R.string.precision_midi_open_catalog),
                        { open(PrecisionMidiCatalog.deltaForcePage) },
                        Modifier.fillMaxWidth().testTag("precision-midi/open"),
                    )
                    SecondaryAction(
                        { open(PrecisionMidiCatalog.homePage) },
                        Modifier.fillMaxWidth().testTag("precision-midi/home"),
                    ) { Text(stringResource(R.string.precision_midi_open_home)) }
                    if (browserUnavailable) {
                        SupportingText(
                            stringResource(R.string.precision_midi_browser_unavailable),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag("precision-midi/browser-error"),
                        )
                    }
                }
            }
            item(key = "import") {
                ProductCard {
                    SectionTitle(stringResource(R.string.precision_midi_import_title))
                    SupportingText(stringResource(R.string.precision_midi_import_detail))
                    PrimaryButton(
                        stringResource(R.string.precision_midi_import_button),
                        onImport,
                        Modifier.fillMaxWidth().testTag("precision-midi/import"),
                    )
                }
            }
        }
    }
}
