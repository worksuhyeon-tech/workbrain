package com.workbrain.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * 한 줄을 눌러 여는 아래 서랍(결정 목록 FR-18 목업 ④⑥ · 업무 지식 FR-35 목업 ③④가 같은 모양):
 * 머리 · 글(크게) · 근거 문장 상자 · 아래 버튼 줄
 */

private val QuoteShape = RoundedCornerShape(10.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LineBottomSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Wb.colors.card,
        scrimColor = Color(0x6609141E),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp), content = content)
    }
}

/** 서랍 안 작은 머리('회의에서 나온 말'·'바뀐 이력' 등) */
@Composable
fun LineSheetLabel(text: String) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Wb.colors.muted, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
}

/** 근거 문장: 옅은 바탕 상자에 ‘…’ */
@Composable
fun QuoteBox(quote: String) {
    Text("‘$quote’", fontSize = 13.sp, color = Wb.colors.body, modifier = Modifier.fillMaxWidth().clip(QuoteShape).background(Wb.colors.surface).padding(horizontal = 10.dp, vertical = 8.dp))
}
