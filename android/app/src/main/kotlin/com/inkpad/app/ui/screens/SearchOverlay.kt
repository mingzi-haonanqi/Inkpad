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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkpad.app.R
import com.inkpad.app.ui.theme.InkLight
import com.inkpad.app.ui.theme.LineLight
import com.inkpad.app.ui.theme.MutedLight
import com.inkpad.app.ui.theme.PaperLight
import com.inkpad.app.ui.theme.PrimaryLight
import com.inkpad.contract.SearchHitDTO

/** 搜索 —— 全屏覆盖层（使用占比 1.5%）。数据来自 SearchRepository。 */
@Composable
fun SearchOverlay(
    query: String,
    hits: List<SearchHitDTO>,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    onResultClick: (SearchHitDTO) -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
            .padding(16.dp),
    ) {
        // 搜索输入框
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(PaperLight)
                .border(1.5.dp, PrimaryLight, RoundedCornerShape(13.dp))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.ic_search),
                contentDescription = null,
                tint = PrimaryLight,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.weight(1f),
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontSize = 14.sp,
                    color = InkLight,
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(PrimaryLight),
                decorationBox = { inner ->
                    if (query.isEmpty()) {
                        Text("搜索手写、标签、页名", fontSize = 14.sp, color = MutedLight)
                    }
                    inner()
                },
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "取消",
                fontSize = 14.sp,
                color = PrimaryLight,
                modifier = Modifier.clickable { onClose() },
            )
        }
        Spacer(Modifier.height(16.dp))

        // 结果计数
        Text(
            text = if (query.isBlank()) "输入关键词开始搜索" else "找到 ${hits.size} 条结果",
            fontSize = 11.sp,
            color = MutedLight,
            modifier = Modifier.padding(start = 2.dp),
        )
        Spacer(Modifier.height(10.dp))

        hits.forEach { hit ->
            SearchResultItem(hit, query) { onResultClick(hit) }
        }

        Spacer(Modifier.weight(1f))
        // 空态提示
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("⌕", fontSize = 30.sp, color = LineLight)
            Spacer(Modifier.height(8.dp))
            Text("手写识别 · 标签 · 页名 全量检索", fontSize = 12.5.sp, color = MutedLight)
        }
    }
}

@Composable
private fun SearchResultItem(hit: SearchHitDTO, keyword: String, onClick: () -> Unit) {
    val title = hit.pageTitle.ifBlank { "未命名页面" }
    val subtitle = "${hit.notebookTitle} · 识别结果"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(PaperLight)
            .border(1.dp, LineLight, RoundedCornerShape(13.dp))
            .clickable { onClick() }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 缩略图占位
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFFFAF9F6))
                .border(1.dp, LineLight, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.ic_brush_pen),
                contentDescription = null,
                tint = InkLight,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column {
            // 高亮关键词
            val annotated = buildAnnotatedString {
                val idx = title.indexOf(keyword)
                if (keyword.isNotEmpty() && idx >= 0) {
                    append(title.substring(0, idx))
                    withStyle(SpanStyle(color = PrimaryLight, background = Color(0x1A2F6BFF))) {
                        append(keyword)
                    }
                    append(title.substring(idx + keyword.length))
                } else {
                    append(title)
                }
            }
            Text(annotated, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = InkLight)
            Spacer(Modifier.height(3.dp))
            // 命中片段（若有）
            val snippet = hit.snippet?.replace("<b>", "")?.replace("</b>", "")
            Text(
                text = if (snippet.isNullOrBlank()) subtitle else "$subtitle · $snippet",
                fontSize = 11.5.sp,
                color = MutedLight,
            )
        }
    }
}
