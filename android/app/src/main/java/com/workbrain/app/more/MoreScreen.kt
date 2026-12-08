package com.workbrain.app.more

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.workbrain.app.BuildConfig
import com.workbrain.app.Supa
import com.workbrain.app.data.GuidelineRow
import com.workbrain.app.data.PlanKind
import com.workbrain.app.data.Server
import com.workbrain.app.record.AttendeesEditor
import com.workbrain.app.record.SharedImport
import com.workbrain.app.record.RecStatus
import com.workbrain.app.record.RecordingService
import com.workbrain.app.tasks.CalendarStore
import com.workbrain.app.ui.GlassIcon
import com.workbrain.app.ui.GlassTint
import com.workbrain.app.ui.PageHeader
import com.workbrain.app.ui.PanePlaceholder
import com.workbrain.app.ui.TwoPane
import com.workbrain.app.ui.WbIcons
import com.workbrain.app.ui.isWideWindow
import com.workbrain.app.ui.SecondaryButton
import com.workbrain.app.ui.SectionLabel
import com.workbrain.app.ui.Wb
import com.workbrain.app.ui.WbCard
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.launch

private enum class MorePage { VOCAB, GUIDELINE, WORK_PLAN }

/**
 * 더보기: 계정(로그아웃·내 이름)·이번 달 AI 비용·내 용어집·회의록 지침·업무계획·구글 캘린더(FR-24a)·앱 정보(글꼴 라이선스).
 * 펼친 화면은 왼쪽 메뉴 / 오른쪽 고른 항목(목업 S09).
 * startPlan: 오늘 탭(화요일 카드·⋮ 업무계획)에서 넘어오면 그 종류(주간·월간)의 업무계획을 바로 연다(FR-33). 한 번 쓰면 onStartUsed로 비운다.
 * 그렇게 연 업무계획은 '← 오늘'·뒤로 가기가 오늘 탭으로 돌아간다(DEC-94, onBackToToday)
 */
@Composable
fun MoreScreen(startPlan: PlanKind? = null, onStartUsed: () -> Unit = {}, onBackToToday: () -> Unit = {}) {
    var opened by rememberSaveable { mutableStateOf<MorePage?>(null) }
    var planKind by rememberSaveable { mutableStateOf(PlanKind.WEEKLY) }
    // 오늘 탭에서 바로 연 업무계획인지. 더보기 메뉴에서 무엇이든 다시 고르면 보통 더보기 화면으로 돌아간다
    var fromToday by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(startPlan) {
        if (startPlan != null) { planKind = startPlan; opened = MorePage.WORK_PLAN; fromToday = true; onStartUsed() }
    }
    val openPage: (MorePage) -> Unit = { opened = it; fromToday = false }
    // '공유 → WorkBrain'으로 받은 스킬 zip은 지침 화면이 열어서 확인 시트까지 이어 간다
    val shared by SharedImport.pending.collectAsStateWithLifecycle()
    val incomingZip = (shared as? SharedImport.Item.SkillZip)?.uri
    LaunchedEffect(incomingZip) { if (incomingZip != null) opened = MorePage.GUIDELINE }
    // 구글 캘린더 허락에서 돌아오면 결과를 알리는 메뉴 화면('구글 캘린더' 칸)을 보인다(FR-24a)
    val calendarResult by CalendarStore.connectResult.collectAsStateWithLifecycle()
    val wide = isWideWindow()
    LaunchedEffect(calendarResult) { if (calendarResult != null && !wide) opened = null }

    val page: @Composable (onBack: (() -> Unit)?) -> Unit = { onBack ->
        when (opened) {
            MorePage.VOCAB -> VocabScreen(onBack)
            MorePage.GUIDELINE -> GuidelineScreen(onBack, incomingZip, onIncomingHandled = { SharedImport.pending.value = null })
            // 오늘 탭에서 왔으면 펼친 화면 오른쪽 칸에도 '← 오늘'을 둔다
            MorePage.WORK_PLAN -> if (fromToday) {
                WorkPlanScreen(onBack = { fromToday = false; opened = null; onBackToToday() }, planKind, backLabel = "오늘")
            } else {
                WorkPlanScreen(onBack, planKind)
            }
            null -> Unit
        }
    }
    if (isWideWindow()) {
        TwoPane(
            leftWeight = 0.4f,
            left = { MoreMenu(openedPage = opened, onOpen = openPage) },
            right = { if (opened != null) page(null) else PanePlaceholder("왼쪽에서 항목을 고르면 여기에 열려요") },
        )
    } else if (opened != null) {
        page { opened = null }
    } else {
        MoreMenu(openedPage = null, onOpen = openPage)
    }
}

/** openedPage: 지침 화면에서 바꾼 상태를 펼친 화면의 왼쪽 메뉴에도 바로 보이게, 열린 화면이 바뀔 때 다시 읽는다 */
@Composable
private fun MoreMenu(openedPage: MorePage?, onOpen: (MorePage) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rec by RecordingService.state.collectAsStateWithLifecycle()
    var costKrw by remember { mutableStateOf<Int?>(null) }
    var license by remember { mutableStateOf<String?>(null) }
    var myNames by remember { mutableStateOf<List<String>?>(null) }
    var myNamesError by remember { mutableStateOf(false) }
    var myNamesLoadFailed by remember { mutableStateOf(false) }
    var guideline by remember { mutableStateOf<GuidelineRow?>(null) }
    val email = Supa.client.auth.currentUserOrNull()?.email.orEmpty()

    LaunchedEffect(Unit) {
        costKrw = runCatching { Server.monthCostKrw() }.getOrNull()
        myNames = runCatching { Server.myNames() }.getOrNull()
        myNamesLoadFailed = myNames == null
    }
    LaunchedEffect(openedPage) { guideline = runCatching { Server.guideline() }.getOrNull() }

    Column(
        Modifier.fillMaxSize().background(Wb.colors.surface).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PageHeader("더보기", "내 방식대로 맞추기")
        WbCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 목업 아바타: 보라 그라데이션 원 + 첫 글자
                Box(
                    Modifier.size(40.dp).background(Brush.linearGradient(listOf(Color(0xFF8B7BF2), Color(0xFFB9A7FF))), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Text(email.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold) }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text("내 계정", style = MaterialTheme.typography.titleSmall, color = Wb.colors.ink)
                    Text(email, style = MaterialTheme.typography.bodySmall, color = Wb.colors.muted)
                }
                SecondaryButton(
                    "로그아웃",
                    enabled = rec.status == RecStatus.IDLE,
                    onClick = { scope.launch { runCatching { Supa.client.auth.signOut() } } },
                )
            }
            if (rec.status != RecStatus.IDLE) {
                Text("녹음 중에는 로그아웃할 수 없어요", style = MaterialTheme.typography.bodySmall, color = Wb.colors.muted, modifier = Modifier.padding(top = 8.dp))
            }
            HorizontalDivider(color = Wb.colors.border, modifier = Modifier.padding(vertical = 12.dp))
            Text("내 이름·호칭", style = MaterialTheme.typography.titleSmall, color = Wb.colors.ink)
            Text(
                "회의·통화에서 이 이름을 불러 맡긴 일은 담당이 '나'로 잡혀요. 새로 처리하는 기록부터 적용돼요.",
                style = MaterialTheme.typography.bodySmall,
                color = Wb.colors.muted,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            myNames?.let { names ->
                AttendeesEditor(
                    names = names,
                    onChange = { changed ->
                        myNames = changed
                        scope.launch {
                            // 저장에 실패하면 화면을 서버 값으로 되돌린다
                            myNamesError = runCatching { Server.saveMyNames(changed) }.isFailure
                            if (myNamesError) myNames = names
                        }
                    },
                    max = 5,
                    placeholder = "이름·호칭 (예: 김하늘, 하늘)",
                    showRecent = false,
                )
            }
            if (myNamesLoadFailed) {
                Text("불러오지 못했어요. 다시 열어 주세요", style = MaterialTheme.typography.bodySmall, color = Wb.colors.muted)
            }
            if (myNamesError) {
                Text("저장하지 못했어요. 다시 시도해 주세요", style = MaterialTheme.typography.bodySmall, color = Wb.colors.muted, modifier = Modifier.padding(top = 4.dp))
            }
        }

        // 순서: 내 계정 → AI 사용 → 받아쓰기 → 회의록 → 앱 정보(11/06 사용자 요청)
        SectionLabel("AI 사용")
        WbCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassIcon(WbIcons.Coin, GlassTint.Orange, size = 44.dp)
                Column(Modifier.padding(start = 12.dp)) {
                    Text("이번 달 AI 처리 비용", style = MaterialTheme.typography.bodySmall, color = Wb.colors.muted)
                    Text(
                        costKrw?.let { "%,d원".format(it) } ?: "—",
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        color = Wb.colors.ink,
                    )
                }
            }
            Text("받아쓰기·회의록 정리에 쓴 금액이에요. 예산 대기선을 넘으면 새 처리를 멈추고 알려 드려요.", style = MaterialTheme.typography.bodySmall, color = Wb.colors.muted)
        }

        SectionLabel("받아쓰기")
        WbCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            InfoRow("내 용어집", "업무 단어 등록 ›") { onOpen(MorePage.VOCAB) }
        }

        SectionLabel("회의록")
        WbCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            val status = when {
                guideline == null -> "›"
                guideline?.guideline.isNullOrBlank() -> "기본 지침 ›"
                else -> "가져온 지침 ›"
            }
            InfoRow("회의록 지침", status) { onOpen(MorePage.GUIDELINE) }
        }

        // 매주 화요일 주간·매월 마지막 주 화요일 월간 업무계획(FR-33, DEC-87). 오늘 탭에도 화요일에만 카드가 뜬다
        SectionLabel("업무계획")
        WbCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            InfoRow("주간·월간 업무계획", "회사 양식 표 ›") { onOpen(MorePage.WORK_PLAN) }
        }

        // 구글 캘린더(FR-24a): 목업 설정 순서처럼 회의록·업무계획 다음
        SectionLabel("구글 캘린더")
        CalendarSection()

        // Claude 연결(FR-21, DEC-120 ④): 목업 설정 순서처럼 구글 캘린더 다음
        SectionLabel("Claude 연결")
        ClaudeSection()

        SectionLabel("앱 정보")
        WbCard {
            InfoRow("버전", BuildConfig.VERSION_NAME, null)
            HorizontalDivider(color = Wb.colors.border)
            InfoRow("글꼴 라이선스", "Pretendard · 나눔손글씨 펜 (SIL OFL 1.1)") {
                license = listOf("Pretendard-OFL.txt", "NanumPenScript-OFL.txt").joinToString("\n\n──────────\n\n") { name ->
                    runCatching { context.assets.open("licenses/$name").bufferedReader().use { it.readText() } }.getOrDefault("")
                }
            }
        }
    }

    license?.let { text ->
        AlertDialog(
            onDismissRequest = { license = null },
            confirmButton = { TextButton(onClick = { license = null }) { Text("닫기") } },
            title = { Text("글꼴 라이선스") },
            text = { Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.verticalScroll(rememberScrollState())) },
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Wb.colors.ink, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodySmall, color = if (onClick != null) Wb.colors.link else Wb.colors.muted)
    }
}
