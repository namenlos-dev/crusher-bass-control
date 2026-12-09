package com.crusher.basscontrol.voice

import com.crusher.basscontrol.data.AutoBassProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandParserTest {

    @Test
    fun wakeWordDetection_matchesComputerWakeWord() {
        assertTrue(VoiceCommandParser.containsWakeWord("computer"))
        assertTrue(VoiceCommandParser.containsWakeWord("computer weiter"))
        assertTrue(VoiceCommandParser.containsWakeWord("computer kick punch"))
        assertFalse(VoiceCommandParser.containsWakeWord("nur normale musik"))
    }

    @Test
    fun parseCommand_recognizesMediaAndBassProfiles() {
        assertEquals(VoiceCommand.MediaNext, VoiceCommandParser.parseCommand("weiter"))
        assertEquals(VoiceCommand.MediaPause, VoiceCommandParser.parseCommand("pause"))
        assertEquals(VoiceCommand.VolumeUp, VoiceCommandParser.parseCommand("lauter"))
        assertEquals(VoiceCommand.OpenSpotify, VoiceCommandParser.parseCommand("spotify"))
        assertEquals(VoiceCommand.BassPause, VoiceCommandParser.parseCommand("bass aus"))
        assertEquals(VoiceCommand.BassPause, VoiceCommandParser.parseCommand("was aus"))
        assertEquals(VoiceCommand.BassPause, VoiceCommandParser.parseCommand("bach auf"))
        assertEquals(VoiceCommand.BassResume, VoiceCommandParser.parseCommand("was an"))
        assertEquals(
            VoiceCommand.SetAutoProfile(AutoBassProfile.KICK_PUNCH),
            VoiceCommandParser.parseCommand("kick punch")
        )
        assertEquals(
            VoiceCommand.SetAutoProfile(AutoBassProfile.ONLY_SUBBASS),
            VoiceCommandParser.parseCommand("only subbass")
        )
        assertNull(VoiceCommandParser.parseCommand("hallo welt"))
    }

    @Test
    fun inlineWakeWordAndCommand_parsesInOneUtterance() {
        val remainder = VoiceCommandParser.stripWakeWord("computer nächster song")
        assertEquals(VoiceCommand.MediaNext, VoiceCommandParser.parseCommand(remainder))
    }

    @Test
    fun directCommands_workWithoutWakeWordAndRejectLongSentences() {
        assertEquals(VoiceCommand.MediaPause, VoiceCommandParser.parseDirectCommand("pause"))
        assertEquals(VoiceCommand.MediaNext, VoiceCommandParser.parseDirectCommand("weiter"))
        assertEquals(VoiceCommand.MediaPrevious, VoiceCommandParser.parseDirectCommand("zurück"))
        assertEquals(VoiceCommand.VolumeUp, VoiceCommandParser.parseDirectCommand("lauter"))
        assertEquals(VoiceCommand.VolumeDown, VoiceCommandParser.parseDirectCommand("leiser"))
        assertNull(VoiceCommandParser.parseDirectCommand("kick punch"))
        assertNull(VoiceCommandParser.parseDirectCommand("ich gehe jetzt weiter nach hause"))
    }
}
