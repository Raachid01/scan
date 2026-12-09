package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.CloudBlue
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.IndigoTool
import com.example.ui.theme.PdfCoral
import com.example.ui.theme.TealTool

@Composable
fun ToolsScreen(
    onSmartScan: () -> Unit,
    onImportImagesToPdf: () -> Unit,
    onIdCardScan: () -> Unit,
    onBatchScan: () -> Unit,
    onOpenFilesForMerge: () -> Unit,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = stringResource(R.string.tools_screen_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.tools_screen_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
        }

        item {
            ToolFeatureCard(
                icon = Icons.Rounded.Image,
                tint = CloudBlue,
                title = stringResource(R.string.tool_images_to_pdf_title),
                subtitle = stringResource(R.string.tool_images_to_pdf_desc),
                testTag = "tool_images_to_pdf",
                onClick = onImportImagesToPdf
            )
        }

        item {
            ToolFeatureCard(
                icon = Icons.Rounded.DocumentScanner,
                tint = EmeraldPrimary,
                title = stringResource(R.string.tool_smart_scan_title),
                subtitle = stringResource(R.string.tool_smart_scan_desc),
                testTag = "tool_smart_scan",
                onClick = onSmartScan
            )
        }

        item {
            ToolFeatureCard(
                icon = Icons.Rounded.Badge,
                tint = TealTool,
                title = stringResource(R.string.tool_id_card_title),
                subtitle = stringResource(R.string.tool_id_card_desc),
                testTag = "tool_id_card",
                onClick = onIdCardScan
            )
        }

        item {
            ToolFeatureCard(
                icon = Icons.Rounded.AutoAwesome,
                tint = GoldAccent,
                title = stringResource(R.string.tool_batch_scan_title),
                subtitle = stringResource(R.string.tool_batch_scan_desc),
                testTag = "tool_batch_scan",
                onClick = onBatchScan
            )
        }

        item {
            ToolFeatureCard(
                icon = Icons.Rounded.MergeType,
                tint = IndigoTool,
                title = stringResource(R.string.tool_merge_pdf_title),
                subtitle = stringResource(R.string.tool_merge_pdf_desc),
                testTag = "tool_merge_pdf",
                onClick = onOpenFilesForMerge
            )
        }

        item {
            ToolFeatureCard(
                icon = Icons.Rounded.CloudSync,
                tint = PdfCoral,
                title = stringResource(R.string.tool_google_sync_title),
                subtitle = stringResource(R.string.tool_google_sync_desc),
                testTag = "tool_google_sync",
                onClick = onSyncNow
            )
        }
    }
}

@Composable
private fun ToolFeatureCard(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(tint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = tint,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
