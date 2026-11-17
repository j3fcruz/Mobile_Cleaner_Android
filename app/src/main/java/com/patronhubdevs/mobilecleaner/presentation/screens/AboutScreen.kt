package com.patronhubdevs.mobilecleaner.presentation.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.patronhubdevs.mobilecleaner.about.AboutInfo
import com.patronhubdevs.mobilecleaner.about.AboutInfoProvider
import com.patronhubdevs.mobilecleaner.about.WebLink
import com.patronhubdevs.mobilecleaner.presentation.common.Hint
import com.patronhubdevs.mobilecleaner.presentation.common.SectionCard
import com.patronhubdevs.mobilecleaner.presentation.common.SectionTitle
import com.patronhubdevs.mobilecleaner.presentation.common.StatRow

/**
 * Settings -> About (PatronHubDevs Android About Signature 1.1). Order: application, device, what's new,
 * product website (only when assigned), publisher website, copyright. No network access is needed to show it.
 */
@Composable
fun AboutScreen() {
    val context = LocalContext.current
    val info = remember(context) { AboutInfoProvider.load(context) }
    val openLink: (WebLink) -> Unit = { link ->
        if (!AboutInfoProvider.open(context, link)) {
            Toast.makeText(context, "No browser available to open this link.", Toast.LENGTH_LONG).show()
        }
    }
    AboutContent(info, openLink)
}

@Composable
private fun AboutContent(info: AboutInfo, openLink: (WebLink) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionCard {
            SectionTitle("Application")
            StatRow("Application", info.appName)
            StatRow("Version", info.versionName)
            StatRow("Build number", info.buildNumber.toString())
            StatRow("Publisher", info.publisher)
            StatRow("Application ID", info.applicationId)
            StatRow("Build type", info.buildType)
        }

        SectionCard {
            SectionTitle("Device")
            StatRow("Android version", info.androidVersion)
        }

        SectionCard {
            SectionTitle("What's new in ${info.versionName}")
            val notes = info.releaseNotes
            if (notes == null) {
                Hint("No release notes are available for this version.")
            } else {
                notes.sections.forEach { section ->
                    Text(section.kind.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    section.items.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }

        info.productWebsite?.let { link ->
            SectionCard {
                SectionTitle("Product")
                LinkRow(link, openLink)
            }
        }

        SectionCard {
            SectionTitle("Publisher")
            StatRow("Publisher", info.publisher)
            LinkRow(info.publisherWebsite, openLink)
        }

        Text(
            info.copyright,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun LinkRow(link: WebLink, openLink: (WebLink) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = "Open ${link.label} in your browser", role = Role.Button) { openLink(link) },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(link.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            link.url,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.primary,
            textDecoration = TextDecoration.Underline,
        )
    }
}
