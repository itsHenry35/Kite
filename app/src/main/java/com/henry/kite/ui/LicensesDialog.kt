package com.henry.kite.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.henry.kite.R
import com.henry.kite.ui.components.KiteDialog
import com.henry.kite.ui.components.KiteTextButton

/** One attribution: project, its license, and the project's page. */
private class LicenseEntry(val name: String, val license: String, val url: String)

/** Flat by design: the libraries that ship in the APK, the code ported into it,
 *  and the community projects the protocol work stands on — all in one list,
 *  every entry with its license and a link. */
private val LICENSES = listOf(
    LicenseEntry(
        name = "AndroidX & Jetpack Compose",
        license = "Apache-2.0",
        url = "https://developer.android.com/jetpack/androidx",
    ),
    LicenseEntry(
        name = "Kotlin & kotlinx.coroutines",
        license = "Apache-2.0",
        url = "https://kotlinlang.org",
    ),
    LicenseEntry(
        name = "Material Design 3",
        license = "Apache-2.0",
        url = "https://m3.material.io",
    ),
    LicenseEntry(
        name = "Bouncy Castle",
        license = "MIT",
        url = "https://www.bouncycastle.org",
    ),
    LicenseEntry(
        name = "JmDNS",
        license = "Apache-2.0",
        url = "https://github.com/jmdns/jmdns",
    ),
    LicenseEntry(
        name = "doubletake",
        license = "LGPL-3.0",
        url = "https://github.com/omarroth/doubletake",
    ),
    LicenseEntry(
        name = "UxPlay",
        license = "GPL-3.0",
        url = "https://github.com/FDH2/UxPlay",
    ),
    LicenseEntry(
        name = "pyatv",
        license = "MIT",
        url = "https://github.com/postlund/pyatv",
    ),
    LicenseEntry(
        name = "XiangTou",
        license = "Apache-2.0",
        url = "https://github.com/luowodeshijie/XiangTou",
    ),
    LicenseEntry(
        name = "shairport-sync",
        license = "MIT",
        url = "https://github.com/mikebrady/shairport-sync",
    ),
)

@Composable
fun LicensesDialog(onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    KiteDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_licenses)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(stringResource(R.string.licenses_note))
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    LICENSES.forEachIndexed { index, entry ->
                        SegmentedListItem(
                            onClick = { uriHandler.openUri(entry.url) },
                            shapes = ListItemDefaults.segmentedShapes(index, LICENSES.size),
                            supportingContent = { Text(entry.license) },
                            trailingContent = {
                                Icon(
                                    Icons.AutoMirrored.Outlined.OpenInNew,
                                    contentDescription = null,
                                )
                            },
                        ) { Text(entry.name) }
                    }
                }
            }
        },
        confirmButton = {
            KiteTextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_ok))
            }
        },
    )
}
