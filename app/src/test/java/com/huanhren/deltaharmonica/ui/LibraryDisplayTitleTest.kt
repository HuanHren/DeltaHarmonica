package com.huanhren.deltaharmonica.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryDisplayTitleTest {
    @Test fun onlyTheLastSupportedExtensionIsHiddenForUnchangedNames() {
        for (suffix in listOf("mid", "midi", "rmid", "json", "dfhs", "zip", "MID")) {
            val file = "旅程.live.$suffix"
            assertEquals("旅程.live", libraryDisplayTitle(file, file))
        }
    }

    @Test fun customNamesUnknownSuffixesAndEmptyStemsStayIntact() {
        assertEquals("我的曲名.mid", libraryDisplayTitle("我的曲名.mid", "original.mid"))
        assertEquals("original.MID", libraryDisplayTitle("original.MID", "original.mid"))
        assertEquals("cover.mp3", libraryDisplayTitle("cover.mp3", "cover.mp3"))
        assertEquals("无扩展名", libraryDisplayTitle("无扩展名", "无扩展名"))
        assertEquals(".mid", libraryDisplayTitle(".mid", ".mid"))
        assertEquals("   .mid", libraryDisplayTitle("   .mid", "   .mid"))
        assertEquals("song.mid ", libraryDisplayTitle("song.mid ", "song.mid "))
    }
}
