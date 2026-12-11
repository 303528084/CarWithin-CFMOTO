package com.example.carwithin.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carwithin.R

/** 品牌符号：开口圆环 + 指针，和 App 图标同一枚图形。 */
@Composable
internal fun BrandGlyph(modifier: Modifier = Modifier) {
    Icon(
        painterResource(R.drawable.ic_carwithin_mark),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = modifier.size(26.dp),
    )
}

/** 分组标题：小号、灰色、拉一点字距，靠留白分组而不是线框。 */
@Composable
internal fun SectionHeader(text: String) {
    Text(
        text,
        modifier = Modifier.padding(start = 6.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelMedium.copy(
            fontSize = 12.5.sp,
            letterSpacing = 0.2.sp,
            fontWeight = FontWeight.Medium,
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

internal enum class PillTone { NEUTRAL, OK, WARN, DANGER }

/** 状态：一个小圆点 + 文字，不用底块，和读数同一套语言。 */
@Composable
internal fun StatusPill(text: String, tone: PillTone = PillTone.NEUTRAL) {
    val fg = when (tone) {
        PillTone.OK -> Color(0xFF14783C)
        PillTone.WARN -> Color(0xFF965400)
        PillTone.DANGER -> Color(0xFFD92D20)
        PillTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Canvas(Modifier.size(6.dp)) { drawCircle(fg) }
        Text(text, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = fg)
    }
}

/**
 * 仪表环：首页的视觉主角。
 *
 * 待机时画一整圈低透明度环（表示「就绪」而不是「进度 32%」）；投屏时画 68% 的实弧，
 * 弧长只表达「在推流」，不冒充码率或车速。
 */
@Composable
internal fun GaugeRing(
    live: Boolean,
    label: String,
    caption: String,
    modifier: Modifier = Modifier,
    ringSize: Dp = 206.dp,
) {
    val scale = ringSize.value / 206f
    val track = Color(0xFFD5E0D9)
    val sweep = Brush.sweepGradient(
        listOf(Color(0xFF34D9A8), Color(0xFF0FA8C8), Color(0xFF34D9A8)),
    )
    Box(modifier.size(ringSize), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 10.dp.toPx() * scale
            val inset = 13.dp.toPx() * scale
            val diameter = size.minDimension - stroke - inset * 2
            val topLeft = Offset((size.width - diameter) / 2, (size.height - diameter) / 2)
            val arcSize = Size(diameter, diameter)
            // 外圈刻度：细虚线，弱化处理。
            val tickSize = Size(diameter + 20.dp.toPx(), diameter + 20.dp.toPx())
            drawArc(
                color = track.copy(alpha = .95f),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset((size.width - tickSize.width) / 2, (size.height - tickSize.height) / 2),
                size = tickSize,
                style = Stroke(
                    width = 1.4.dp.toPx() * scale,
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.6f * scale, 7f * scale), 0f),
                ),
            )
            drawArc(
                color = track,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            drawArc(
                brush = sweep,
                startAngle = -90f,
                sweepAngle = if (live) 360f * .68f else 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                alpha = if (live) 1f else .32f,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                label,
                style = MaterialTheme.typography.displaySmall.copy(fontSize = (32 * scale).sp),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                caption,
                style = MaterialTheme.typography.labelMedium.copy(letterSpacing = (3 * scale).sp, fontSize = (12 * scale).sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** 主操作：整屏只有一颗，56 高胶囊，白字压翠绿底。 */
@Composable
internal fun PrimaryAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = RoundedCornerShape(999.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = Color.White,
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp, pressedElevation = 0.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}

/** 次要操作：白底胶囊 + 发丝描边；danger 用实色红，和主操作同样大。 */
@Composable
internal fun GhostAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
) {
    if (danger) {
        Button(
            onClick = onClick,
            modifier = modifier.heightIn(min = 56.dp),
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = Color.White,
            ),
            elevation = ButtonDefaults.buttonElevation(defaultElevation = 1.dp, pressedElevation = 0.dp),
        ) {
            Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = modifier.heightIn(min = 56.dp),
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, Color(0x1F12211C)),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = Color.White,
                contentColor = Color(0xFF0B7A5C),
            ),
        ) {
            Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}