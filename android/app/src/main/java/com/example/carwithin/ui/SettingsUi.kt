package com.example.carwithin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as UiColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carwithin.R

// 行图标只上色，不做底板：翠绿为主，青/橙只用于网络与警示。
internal val Blue = UiColor(0xFF0F8F9E)
internal val Indigo = UiColor(0xFF00A87E)
internal val Orange = UiColor(0xFFB26A00)
internal val Red = UiColor(0xFFD92D20)

/** 分组：标题 + 白色圆角卡片，组与组之间靠留白分开，组内用 1px 细线。 */
@Composable
internal fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        if (title != null) SectionHeader(title)
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = UiColor.White,
            shadowElevation = 5.dp,
            tonalElevation = 0.dp,
        ) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

/** 组内分隔线：从内容左边距起，通到卡片右边缘。 */
@Composable
internal fun Rule() = HorizontalDivider(
    modifier = Modifier.padding(start = 16.dp),
    thickness = 1.dp,
    color = MaterialTheme.colorScheme.outlineVariant,
)

/**
 * 设置行：线性图标 + 标题/说明 + 尾部（开关或箭头）。
 *
 * 整行可点时才加箭头；`trailing` 与箭头二选一，不并列。
 */
@Composable
internal fun Setting(
    icon: ImageVector,
    accent: UiColor,
    label: String,
    detail: String? = null,
    enabled: Boolean = true,
    external: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val action = if (onClick == null) Modifier else Modifier.clickable(enabled = enabled, onClick = onClick)
    Row(
        Modifier.fillMaxWidth().then(action).heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (enabled) accent else accent.copy(alpha = .38f)
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.5.sp),
                fontWeight = FontWeight.Medium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        when {
            trailing != null -> trailing()
            onClick != null && enabled -> Icon(
                if (external) ImageVector.vectorResource(R.drawable.ic_external_link)
                else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = if (external) MaterialTheme.colorScheme.primary else UiColor(0xFFBFCAC2),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** 组内提示文字：浅灰小字，和行之间用留白隔开，不加线。 */
@Composable
internal fun RowNote(text: String) {
    Text(
        text,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}