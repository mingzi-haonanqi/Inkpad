package com.inkpad.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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
import com.inkpad.contract.NotebookDTO

/** 笔记本头像配色（首字底），按 id 稳定取色。 */
private val NOTEBOOK_ACCENTS = listOf(
    Color(0x1F2F6BFF), Color(0x1FE5484D), Color(0x1F2FBF71),
    Color(0x1F9B5DE5), Color(0x1FF5A623), Color(0x1F00A6A6),
)

/** 库 —— 全屏主界面（使用占比 8%）。数据来自 NotebookRepository。 */
@Composable
fun LibraryDrawer(
    notebooks: List<NotebookDTO>,
    onClose: () -> Unit,
    onNotebookClick: (NotebookDTO) -> Unit = {},
    onCreateNotebook: (String) -> Unit = {},
) {
    var showCreate by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PaperLight)
            .padding(16.dp),
    ) {
        // 头部
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("库", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = InkLight)
            Spacer(Modifier.weight(1f))
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.ic_search),
                contentDescription = "搜索",
                tint = InkLight,
                modifier = Modifier
                    .size(20.dp)
                    .clickable { onClose() },
            )
        }
        Spacer(Modifier.height(18.dp))

        // 笔记本列表（真实数据）
        if (notebooks.isEmpty()) {
            Text(
                "还没有笔记本，点下方新建一本开始书写",
                fontSize = 13.sp,
                color = MutedLight,
                modifier = Modifier.padding(vertical = 16.dp),
            )
        } else {
            SectionLabel("全部")
            notebooks.forEach { nb ->
                NotebookItem(nb, notebooks.indexOf(nb)) { onNotebookClick(nb) }
            }
        }

        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(4.dp))
        // 新建笔记本
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(1.5.dp, LineLight, RoundedCornerShape(14.dp))
                .clickable { showCreate = true },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text("＋ 新建笔记本", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = InkLight)
        }
    }

    // 新建笔记本输入对话框
    if (showCreate) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.3f))
                .clickable { showCreate = false },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 40.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White)
                    .clickable(enabled = false) {}
                    .padding(20.dp),
            ) {
                Text("新建笔记本", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = InkLight)
                Spacer(Modifier.height(16.dp))
                BasicTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(PaperLight)
                        .border(1.5.dp, PrimaryLight, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = InkLight),
                    cursorBrush = SolidColor(PrimaryLight),
                    decorationBox = { inner ->
                        if (newTitle.isEmpty()) {
                            Text("输入笔记本名称", fontSize = 14.sp, color = MutedLight)
                        }
                        inner()
                    },
                )
                Spacer(Modifier.height(18.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        "取消",
                        fontSize = 14.sp,
                        color = MutedLight,
                        modifier = Modifier
                            .clickable { showCreate = false; newTitle = "" }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "创建",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = PrimaryLight,
                        modifier = Modifier
                            .clickable {
                                onCreateNotebook(newTitle.trim())
                                showCreate = false
                                newTitle = ""
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = MutedLight,
        modifier = Modifier.padding(start = 2.dp, top = 4.dp, bottom = 10.dp),
    )
}

@Composable
private fun NotebookItem(notebook: NotebookDTO, index: Int, onClick: () -> Unit) {
    val accent = NOTEBOOK_ACCENTS[index % NOTEBOOK_ACCENTS.size]
    val avatar = notebook.title.firstOrNull()?.toString() ?: "砚"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
            .border(1.dp, LineLight, RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 头像
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(accent),
            contentAlignment = Alignment.Center,
        ) {
            Text(avatar, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = PrimaryLight)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(notebook.title, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = InkLight)
            Spacer(Modifier.height(3.dp))
            Text("${notebook.pageCount} 页", fontSize = 11.5.sp, color = MutedLight)
        }
        Text("›", fontSize = 18.sp, color = MutedLight)
    }
}
