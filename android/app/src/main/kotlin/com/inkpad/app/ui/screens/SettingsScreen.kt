package com.inkpad.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkpad.app.R
import com.inkpad.app.ui.theme.InkLight
import com.inkpad.app.ui.theme.LineLight
import com.inkpad.app.ui.theme.MutedLight
import com.inkpad.app.ui.theme.PaperLight
import com.inkpad.app.ui.theme.PrimaryLight
import com.inkpad.contract.SettingsDTO
import com.inkpad.contract.SettingsPatch

/** 设置 —— 抽屉内二级页（使用占比 0.5%）。数据来自 SettingsRepository。 */
@Composable
fun SettingsScreen(
    settings: SettingsDTO,
    onSettingsChange: (SettingsPatch) -> Unit,
    onBack: () -> Unit,
) {
    // 防误触灵敏度：level 0=低 1=标准 2=高
    val palmRejectLabel = when (settings.palmRejectionLevel) {
        0 -> "低"
        2 -> "高"
        else -> "标准"
    }
    // 工具栏大小：standard=标准
    val toolbarSizeLabel = when (settings.toolbarSize) {
        "small" -> "小"
        "large" -> "大"
        else -> "标准"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
            .padding(16.dp),
    ) {
        // 头部
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.ic_back),
                contentDescription = "返回",
                tint = InkLight,
                modifier = Modifier
                    .width(40.dp)
                    .height(40.dp)
                    .clickable { onBack() }
                    .padding(8.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text("设置", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = InkLight)
        }
        Spacer(Modifier.height(8.dp))

        GroupTitle("手感偏好")
        SettingRow(label = "防误触灵敏度") {
            SegmentedControl(
                options = listOf("低", "标准", "高"),
                selected = palmRejectLabel,
                onSelect = { label ->
                    val level = when (label) {
                        "低" -> 0
                        "高" -> 2
                        else -> 1
                    }
                    onSettingsChange(SettingsPatch(palmRejectionLevel = level))
                },
            )
        }
        SettingRow(label = "工具栏自动隐藏") {
            Switch(
                checked = settings.toolbarAutoHide,
                onToggle = { onSettingsChange(SettingsPatch(toolbarAutoHide = it)) },
            )
        }
        SettingRow(label = "工具栏大小") {
            SegmentedControl(
                options = listOf("小", "标准", "大"),
                selected = toolbarSizeLabel,
                onSelect = { label ->
                    val size = when (label) {
                        "小" -> "small"
                        "大" -> "large"
                        else -> "standard"
                    }
                    onSettingsChange(SettingsPatch(toolbarSize = size))
                },
            )
        }

        GroupTitle("数据与备份")
        SettingRow(label = "导出备份包") {
            Text("›", fontSize = 13.sp, color = MutedLight)
        }
        SettingRow(label = "还原备份") {
            Text("›", fontSize = 13.sp, color = MutedLight)
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = MutedLight,
        modifier = Modifier.padding(start = 2.dp, top = 10.dp, bottom = 10.dp),
    )
}

@Composable
private fun SettingRow(label: String, trailing: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(PaperLight)
            .border(1.dp, LineLight, RoundedCornerShape(13.dp))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 14.sp, color = InkLight)
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

@Composable
private fun SegmentedControl(
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(Color(0xFFF4F2EA))
            .padding(3.dp),
    ) {
        options.forEach { option ->
            val isOn = option == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (isOn) Color.White else Color.Transparent)
                    .clickable { onSelect(option) }
                    .padding(horizontal = 11.dp, vertical = 4.dp),
            ) {
                Text(
                    option,
                    fontSize = 12.sp,
                    color = if (isOn) InkLight else MutedLight,
                    fontWeight = if (isOn) FontWeight.Medium else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun Switch(checked: Boolean, onToggle: (Boolean) -> Unit) {
    Box(
        modifier = Modifier
            .width(44.dp)
            .height(26.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (checked) PrimaryLight else LineLight)
            .clickable { onToggle(!checked) },
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .padding(3.dp)
                .width(20.dp)
                .height(20.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White),
        )
    }
}
