package io.github.odomu.honorduo.ui.dialog

import android.content.res.AssetManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.odomu.honorduo.BuildConfig
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.ui.manager.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Represents a parsed Markdown block element for changelog presentation.
 */
internal sealed interface MdNode {
    data class Heading(val level: Int, val text: String) : MdNode
    data class ListItem(val title: String, val content: String) : MdNode
    data class Paragraph(val text: String) : MdNode
    data class Quote(val text: String) : MdNode
    data object Divider : MdNode
}

/**
 * Parsed changelog document containing target version and sequential content nodes.
 */
internal data class ReleaseNoteDoc(
    val version: String,
    val nodes: List<MdNode>,
)

// A null state is loading. Only a completed lookup can report missing notes.
private data class LoadedNotes(val document: ReleaseNoteDoc?)

// The updater already checks the configured HonorDuoX repo at startup. Never mix
// another repository's latest release (or a previous dialog's result) into this one.
internal fun loadReleaseNotes(
    assets: AssetManager,
    version: String,
    notes: String?,
    repo: String = BuildConfig.REPO_SLUG,
): ReleaseNoteDoc? {
    val target = version.substringBefore('-')
    fun parseMatching(text: String): ReleaseNoteDoc? {
        val doc = parseMarkdownDoc(text)
        if (doc.nodes.isEmpty() || (doc.version.isNotBlank() && doc.version != target)) return null
        return doc.copy(version = target)
    }

    if (!notes.isNullOrBlank()) parseMatching(notes)?.let { return it }
    val file = "release-notes-$target.md"
    try {
        assets.open(file).bufferedReader().use { parseMatching(it.readText()) }?.let { return it }
    } catch (_: IOException) {
        // A newer release may have an empty body and no bundled asset yet.
    }
    if (repo.isBlank() || !Regex("""\d+\.\d+\.\d+""").matches(target)) return null
    val url = URL("https://raw.githubusercontent.com/$repo/v$target/docs/release-notes/$file")
    return try {
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 5000
            connection.readTimeout = 8000
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            connection.inputStream.bufferedReader().use { parseMatching(it.readText()) }
        } finally {
            connection.disconnect()
        }
    } catch (_: IOException) {
        null
    }
}

private fun releaseCodeOf(version: String): Int {
    val parts = version.trim().removePrefix("v").removePrefix("V")
        .split('.').mapNotNull { it.toIntOrNull() }
    if (parts.isEmpty()) return 0
    return parts.getOrElse(0) { 0 } * 10000 + parts.getOrElse(1) { 0 } * 100 + parts.getOrElse(2) { 0 }
}

/**
 * Parses raw Markdown text into structured AST nodes for UI rendering.
 */
internal fun parseMarkdownDoc(markdown: String): ReleaseNoteDoc {
    var detectedVersion = ""
    val nodes = mutableListOf<MdNode>()

    for (rawLine in markdown.lines()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue

        // Horizontal dividers
        if (line == "---" || line == "***" || line == "___") {
            nodes.add(MdNode.Divider)
            continue
        }

        // Heading tags (#, ##, ###, ...)
        if (line.startsWith("#")) {
            val level = line.takeWhile { it == '#' }.length
            val headingText = line.drop(level).trim()
            val verMatch = Regex("""(?i)^(?:HonorDuoX?\s*)?v?(\d+\.\d+(?:\.\d+)?)\b""").find(headingText)
            if (verMatch != null && detectedVersion.isEmpty()) {
                detectedVersion = verMatch.groupValues[1]
            }
            if (!isRedundantVersionHeading(headingText)) {
                nodes.add(MdNode.Heading(level, headingText))
            }
            continue
        }

        // Blockquotes
        if (line.startsWith(">")) {
            nodes.add(MdNode.Quote(line.removePrefix(">").trim()))
            continue
        }

        // Bullet lists and numbered lists
        val isBullet = line.startsWith("- ") || line.startsWith("* ") || line.startsWith("+ ")
        val isNumbered = Regex("""^\d+\.\s+""").containsMatchIn(line)

        if (isBullet || isNumbered) {
            val itemRaw = if (isBullet) {
                line.substring(2).trim()
            } else {
                line.replaceFirst(Regex("""^\d+\.\s+"""), "").trim()
            }

            val boldMatch = Regex("""\*\*(.*?)\*\*[:：]?(.*)""").find(itemRaw)
            if (boldMatch != null) {
                val title = boldMatch.groupValues[1].trim()
                val content = boldMatch.groupValues[2].trim()
                nodes.add(MdNode.ListItem(title, content))
            } else {
                nodes.add(MdNode.ListItem("", itemRaw))
            }
            continue
        }

        // Standard body paragraphs
        nodes.add(MdNode.Paragraph(line))
    }

    return ReleaseNoteDoc(detectedVersion, nodes)
}

private fun isRedundantVersionHeading(text: String): Boolean {
    val clean = text.trim()
    if (Regex("""^(?i)(?:HonorDuoX?\s*)?(?:v)?\d+\.\d+(?:\.\d+)?$""").matches(clean)) return true
    if (Regex("""^(?i)(?:HonorDuoX?\s+)?(?:v)?(?:\d+\.\d+(?:\.\d+)?\s+)?(?:更新日志|版本说明|Changelog|Release Notes)$""").matches(clean)) return true
    return false
}

private fun formatNoteSize(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes < 1024L * 1024L -> "%.1f KB".format(Locale.ROOT, bytes / 1024f)
    else -> "%.1f MB".format(Locale.ROOT, bytes / (1024f * 1024f))
}

/**
 * Dialog displaying parsed changelog notes with download progress and action buttons.
 */
@Composable
internal fun ReleaseNotesDialog(
    show: Boolean,
    info: UpdateInfo? = null,
    currentVersion: String? = null,
    downloadProgress: Float? = null,
    dontRemind: Boolean = false,
    onDontRemindChange: ((Boolean) -> Unit)? = null,
    onDismiss: () -> Unit,
    onDownload: ((UpdateInfo) -> Unit)? = null,
) {
    if (!show) return
    val assets = LocalContext.current.assets
    val targetVersionName = info?.version ?: currentVersion ?: BuildConfig.VERSION_NAME
    val targetVersionCode = info?.versionCode?.takeIf { it > 0 }
        ?: releaseCodeOf(targetVersionName.substringBefore('-'))
    val versionBadgeText = if (targetVersionCode > 0) "v$targetVersionName ($targetVersionCode)" else "v$targetVersionName"
    val dialogTitle = "${stringResource(R.string.release_notes_title)} $versionBadgeText"

    val dialogSummary = if (info != null && currentVersion != null) {
        stringResource(R.string.update_dialog_summary, currentVersion, formatNoteSize(info.apkSize))
    } else {
        null
    }

    OverlayDialog(
        show = true,
        title = dialogTitle,
        summary = dialogSummary,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(),
        ) {
            // Read the result inside the popup's composition. Capturing an outer
            // document while observing a separate loading flag can show stale null.
            val result = key(targetVersionName, info?.notes) {
                val loaded by produceState<LoadedNotes?>(initialValue = null) {
                    value = withContext(Dispatchers.IO) {
                        LoadedNotes(loadReleaseNotes(assets, targetVersionName, info?.notes))
                    }
                }
                loaded
            }
            val currentDoc = result?.document
            if (result == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(size = 20.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.release_notes_loading),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            } else if (currentDoc != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (node in currentDoc.nodes) {
                        RenderMarkdownNode(node = node)
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.release_notes_unavailable),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }

            if (downloadProgress != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val pct = (downloadProgress * 100f).toInt()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.update_downloading, pct),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.primary,
                        )
                    }
                    LinearProgressIndicator(
                        progress = downloadProgress.takeIf { it > 0f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (info != null && onDontRemindChange != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onDontRemindChange(!dontRemind) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        state = if (dontRemind) ToggleableState.On else ToggleableState.Off,
                        onClick = { onDontRemindChange(!dontRemind) },
                    )
                    Text(
                        text = stringResource(R.string.update_dont_remind),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            if (info != null && onDownload != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TextButton(
                        text = stringResource(R.string.update_dialog_later),
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = { onDownload(info) },
                        enabled = downloadProgress == null,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = if (downloadProgress != null) {
                                stringResource(R.string.update_downloading, (downloadProgress * 100f).toInt())
                            } else {
                                stringResource(R.string.update_download)
                            }
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        text = stringResource(R.string.release_notes_close),
                        onClick = onDismiss,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/**
 * Renders individual Markdown AST nodes into styled Compose components.
 */
@Composable
private fun RenderMarkdownNode(node: MdNode) {
    when (node) {
        is MdNode.Heading -> {
            when (node.level) {
                1 -> {
                    Text(
                        text = node.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                    )
                }
                2 -> {
                    val chipColor = when {
                        node.text.contains("添加") || node.text.contains("Add", ignoreCase = true) || node.text.contains("核心") ->
                            Color(0xFF2E7D32)
                        node.text.contains("修复") || node.text.contains("Fix", ignoreCase = true) ->
                            Color(0xFFE65100)
                        node.text.contains("变更") || node.text.contains("Change", ignoreCase = true) ->
                            Color(0xFF5E35B1)
                        else -> MiuixTheme.colorScheme.primary
                    }
                    Box(
                        modifier = Modifier
                            .padding(top = 12.dp, bottom = 4.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(chipColor.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = node.text,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = chipColor,
                        )
                    }
                }
                3 -> {
                    Text(
                        text = node.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                    )
                }
                else -> {
                    Text(
                        text = node.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                    )
                }
            }
        }

        is MdNode.ListItem -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.5.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 6.5.dp, end = 8.dp)
                        .size(4.5.dp)
                        .clip(CircleShape)
                        .background(MiuixTheme.colorScheme.primary),
                )
                val annotatedText = buildAnnotatedString {
                    if (node.title.isNotEmpty()) {
                        withStyle(
                            SpanStyle(
                                fontWeight = FontWeight.SemiBold,
                                color = MiuixTheme.colorScheme.onSurface,
                                fontSize = 13.sp,
                            )
                        ) {
                            append(node.title)
                        }
                        if (node.content.isNotEmpty()) {
                            withStyle(
                                SpanStyle(
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    fontSize = 13.sp,
                                )
                            ) {
                                append("：")
                                append(renderInlineMarkdown(node.content))
                            }
                        }
                    } else {
                        withStyle(
                            SpanStyle(
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                fontSize = 13.sp,
                            )
                        ) {
                            append(renderInlineMarkdown(node.content))
                        }
                    }
                }
                Text(
                    text = annotatedText,
                    lineHeight = 18.5.sp,
                )
            }
        }

        is MdNode.Paragraph -> {
            Text(
                text = renderInlineMarkdown(node.text),
                fontSize = 13.sp,
                lineHeight = 18.5.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }

        is MdNode.Quote -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MiuixTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = renderInlineMarkdown(node.text),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }

        is MdNode.Divider -> {
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MiuixTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            )
        }
    }
}

/**
 * Strips raw Markdown formatting marks for clean body rendering.
 */
private fun renderInlineMarkdown(text: String): String {
    return text.replace("**", "").replace("*", "").replace("`", "")
}
