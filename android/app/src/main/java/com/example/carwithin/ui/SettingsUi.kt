package com.example.carwithin.ui

import androidx.compose.foundation.background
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as UiColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import com.example.carwithin.R

// 行图标用实色底板 + 白图标的旧座舱风格；颜色语义与 MainActivity 里的同名配色一致。
internal val Blue = UiColor(0xFF1575D4)
internal val Indigo = UiColor(0xFF5759D4)
internal val Orange = UiColor(0xFFAC5314)
internal val Red = UiColor(0xFFB02A2A)

/**
 * 分组：可选的标题 + 一个纵向容器。
 *
 * 阶段 A 只是把 `MainActivity` 里的同名私有实现原样搬出来（配色与间距都不动），
 * 这样「搬家」本身不改变任何界面像素；视觉改版留到后续的界面重构。
 */
@Composable
internal fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        if (title != null) {
            Text(
                title,
                modifier = Modifier.padding(start = 6.dp, bottom = 8.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

/** 组内分隔线：从图标右侧起，右侧通到边缘。 */
@Composable
internal fun Rule() = HorizontalDivider(
    modifier = Modifier.padding(start = 66.dp, end = 16.dp),
    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .65f),
)

/**
 * 设置行：实色图标底板 + 标题/说明 + 尾部（开关或箭头）。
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
        Modifier.fillMaxWidth().then(action).heightIn(min = 62.dp)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tileColor = if (enabled) accent else accent.copy(alpha = .48f)
        Box(Modifier.size(36.dp).background(tileColor, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = UiColor.White, modifier = Modifier.size(22.dp))
        }
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (trailing != null) trailing()
        else if (onClick != null && enabled) Icon(
            if (external) ImageVector.vectorResource(R.drawable.ic_external_link)
            else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = if (external) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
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
