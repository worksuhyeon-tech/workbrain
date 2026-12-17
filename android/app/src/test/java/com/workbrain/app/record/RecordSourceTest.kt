package com.workbrain.app.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecordSourceTest {
    @Test fun `공유 음성은 종류가 통화일 때만 통화`() {
        assertEquals("통화", RecordSource.label("call-share", "call"))
        assertEquals("가져온 파일", RecordSource.label("call-share", "work"))
        assertEquals("파일", RecordSource.label("call-share", "meeting", short = true))
        assertEquals("가져온 파일", RecordSource.label("call-share", null))
    }

    @Test fun `나머지 길은 종류와 상관없음`() {
        assertEquals("녹음", RecordSource.label("recording", "call"))
        assertEquals("파일", RecordSource.label("upload", "work", short = true))
        assertEquals("받아쓴 글", RecordSource.label("text-import", "meeting"))
        assertEquals("Claude", RecordSource.label("claude", "work"))
        assertNull(RecordSource.label("claude", "work", short = true))
        assertNull(RecordSource.label(null, null))
    }
}
