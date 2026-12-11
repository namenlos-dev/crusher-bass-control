"""Unit tests for the Python Desktop Crusher Bass Control engine, protocol, and voice parser."""

import math
import plistlib
import tempfile
import unittest
from pathlib import Path

import numpy as np

from autostart import (
    build_linux_desktop_entry,
    build_macos_launch_agent_plist,
    build_windows_run_command,
    is_autostart_enabled,
    set_autostart,
)
from bluetooth_manager import (
    level_percent_to_anc_gain_db,
    matches_crusher_device,
    parse_crusher_level_percent,
    parse_race_custom_peq_ui,
    parse_race_eq_index,
    parse_race_multipoint,
    race_save_custom_peq_ui,
    race_select_anc_filter,
    race_set_anc_gain_db,
    race_set_custom_peq_realtime,
    race_set_eq,
    race_set_multipoint,
    should_send_level,
)
from boost_engine import FrequencyBoostEngine
from i18n import get_strings
from models import AppLanguage, AutoBassProfile, BassControlMode, BassEngineConfig
from spatial_audio import DesktopSpatialAudioController
from voice_control import VoiceCommandParser


class TestDesktopCrusherApp(unittest.TestCase):
    def test_protocol_matching_and_level_parsing(self):
        self.assertTrue(matches_crusher_device("Crusher ANC 2", "AA:BB:CC:DD:EE:FF"))
        self.assertTrue(matches_crusher_device("Headset", "30:E1:AA:11:22:33"))
        self.assertFalse(matches_crusher_device("Other", "11:22:33:44:55:66"))

        self.assertEqual(parse_crusher_level_percent("level: 10/10"), 100)
        self.assertEqual(parse_crusher_level_percent("level: 6/10"), 60)
        self.assertEqual(parse_crusher_level_percent("level: 42"), 42)
        self.assertIsNone(parse_crusher_level_percent("OK"))

        self.assertFalse(should_send_level(50, 10, 1.05, 1.00))
        self.assertFalse(should_send_level(53, 50, 1.10, 1.00))
        self.assertTrue(should_send_level(54, 50, 1.08, 1.00))
        self.assertTrue(should_send_level(0, 2, 1.08, 1.00))
        self.assertFalse(should_send_level(0, 0, 1.08, 1.00))

    def test_boost_engine_10_band_and_full_auto(self):
        cfg = BassEngineConfig(control_mode=BassControlMode.MANUAL, threshold_db=-35.0, attack_ms=20.0, release_ms=150.0)
        engine = FrequencyBoostEngine(cfg)

        # Silence stays 0
        sr = 48_000
        silence = np.zeros(2048, dtype=np.float32)
        frame = engine.process_pcm(silence, sr, 100.0)
        self.assertEqual(frame.target_level, 0)
        self.assertEqual(len(frame.effective_control_points), 10)

        # Pure 45 Hz sine wave triggers strong bass output
        t = np.arange(2048, dtype=np.float32) / sr
        sine_45 = (0.9 * np.sin(2.0 * math.pi * 45.0 * t)).astype(np.float32)
        hit = engine.process_pcm(sine_45, sr, 150.0)
        self.assertGreater(hit.target_level, 40)

        # Full-Auto adapts to 10 bands
        engine.update_config(BassEngineConfig(control_mode=BassControlMode.FULL_AUTO, auto_profile=AutoBassProfile.ONLY_SUBBASS))
        ts = 200.0
        last = hit
        for _ in range(30):
            ts += 40.0
            last = engine.process_pcm(sine_45, sr, ts)
        self.assertEqual(len(last.effective_control_points), 10)
        self.assertGreater(last.effective_control_points[1].boost_percent, last.effective_control_points[8].boost_percent + 40.0)

    def test_voice_parser_direct_and_wake_word(self):
        self.assertTrue(VoiceCommandParser.contains_wake_word("computer weiter"))
        self.assertEqual(VoiceCommandParser.parse_direct_command("pause").kind, "media_pause")
        self.assertEqual(VoiceCommandParser.parse_direct_command("weiter").kind, "media_next")
        self.assertEqual(VoiceCommandParser.parse_direct_command("lauter").kind, "volume_up")
        self.assertIsNone(VoiceCommandParser.parse_direct_command("kick punch"))
        self.assertEqual(VoiceCommandParser.parse_command("kick punsch").profile, AutoBassProfile.KICK_PUNCH)
        self.assertEqual(VoiceCommandParser.parse_command("auto eq").profile, AutoBassProfile.AUTO)

    def test_full_auto_eq_switches_presets_by_song_signature(self):
        sr = 48_000
        t = np.arange(2048, dtype=np.float32) / sr

        # 1. Deep 32 Hz sub-bass track -> Auto EQ selects Only Subbass or Tiefbass
        engine = FrequencyBoostEngine(
            BassEngineConfig(control_mode=BassControlMode.FULL_AUTO, auto_profile=AutoBassProfile.AUTO)
        )
        sub_wave = (0.85 * np.sin(2.0 * math.pi * 32.0 * t)).astype(np.float32)
        ts = 100.0
        frame = engine.process_pcm(sub_wave, sr, ts)
        for _ in range(30):
            ts += 40.0
            frame = engine.process_pcm(sub_wave, sr, ts)
        self.assertIn("Auto EQ → ", frame.detected_signature_label or "")
        self.assertTrue(
            frame.detected_signature_label in ("Auto EQ → Only Subbass", "Auto EQ → Tiefbass"),
            f"Unexpected sub-bass Auto EQ label: {frame.detected_signature_label}",
        )

        # 2. Song change to upper/mid-bass 125 Hz track -> Auto EQ selects Mid-Bass
        engine.on_new_song_detected()
        mid_wave = (0.75 * np.sin(2.0 * math.pi * 125.0 * t)).astype(np.float32)
        for _ in range(30):
            ts += 40.0
            frame = engine.process_pcm(mid_wave, sr, ts)
        self.assertEqual(frame.detected_signature_label, "Auto EQ → Mid-Bass")

        # 3. Song change to quiet calm acoustic track -> Auto EQ selects Warm
        engine.on_new_song_detected()
        quiet_wave = (0.04 * np.sin(2.0 * math.pi * 65.0 * t)).astype(np.float32)
        for _ in range(30):
            ts += 40.0
            frame = engine.process_pcm(quiet_wave, sr, ts)
        self.assertEqual(frame.detected_signature_label, "Auto EQ → Warm")

    def test_i18n_all_languages_complete(self):
        base_keys = set(get_strings(AppLanguage.EN).keys())
        for lang in AppLanguage:
            strings = get_strings(lang)
            self.assertEqual(set(strings.keys()), base_keys, f"Key mismatch for {lang}")
            self.assertTrue(all(v.strip() for v in strings.values()))

    def test_airoha_race_packets(self):
        self.assertEqual(race_set_eq(1).hex().upper(), "055A05000009000001")
        self.assertEqual(race_set_eq(4).hex().upper(), "055A05000009000004")
        self.assertEqual(parse_race_eq_index(bytes.fromhex("055B070001090000000308")), 3)

        self.assertEqual(race_set_multipoint(False).hex().upper(), "055A0500822C100000")
        self.assertEqual(race_set_multipoint(True).hex().upper(), "055A0500822C100001")
        self.assertTrue(parse_race_multipoint(bytes.fromhex("055B0600832C00100001")))
        self.assertFalse(parse_race_multipoint(bytes.fromhex("055B0600832C00100000")))

        self.assertEqual(race_select_anc_filter(False).hex().upper(), "055A0600060E000A0100")
        self.assertEqual(race_select_anc_filter(True).hex().upper(), "055A0600060E000A0900")
        self.assertEqual(race_set_anc_gain_db(0.0).hex().upper(), "055A0600060E000F0000")
        self.assertEqual(race_set_anc_gain_db(-20.0).hex().upper(), "055A0600060E000F30F8")
        self.assertAlmostEqual(level_percent_to_anc_gain_db(50), -10.0)

        # Custom 5-Band Hardware PEQ packets (0x0E2B UI save + 0x0E03 Realtime DSP biquads)
        gains = [6.0, -2.0, -3.0, 2.0, 5.0]
        ui_pkt = race_save_custom_peq_ui(gains)
        self.assertEqual(len(ui_pkt), 199)  # 4-byte header + 0x00C3 (195) payload
        self.assertEqual(ui_pkt[:6].hex().upper(), "055AC3002B0E")

        rt_pkt = race_set_custom_peq_realtime(gains)
        self.assertEqual(len(rt_pkt), 231)  # 4-byte header + 0x00E3 (227) payload
        self.assertEqual(rt_pkt[:6].hex().upper(), "055AE300030E")

        # Verify bit-for-bit match against real captured Skullcandy AB1568 44.1 kHz Band 1..4 coefficients
        cap_gains = [9.989062, -5.368125, -2.688125, 1.7896874, 4.53]
        cap_rt = race_set_custom_peq_realtime(cap_gains)
        sr441 = cap_rt[15 : 15 + 106]
        # Band 1 (12 kHz) = ff7f00ff 630a0030 081600c8 7c0c00f9 60340073
        self.assertEqual(sr441[22:42].hex(), "ff7f00ff630a0030081600c87c0c00f960340073")
        # Band 4 (250 Hz) = ff7f00ff e481008c 5f7c00e3 668300e4 5a7900b6
        self.assertEqual(sr441[82:102].hex(), "ff7f00ffe481008c5f7c00e3668300e45a7900b6")

        # Parse real captured NVKey 0xEF00 response from Crusher ANC 2
        real_resp = bytes.fromhex(
            "055BBD00000AB9000000000000010270170000B0040000C11900005B000000"
            "0102A861000029FEFFFF506B00005B0000000102A086010035FFFFFF42AD0100"
            "5B0000000102801A0600A800000008B506005B0000000102804F1200C5010000"
            "191F14005B000000"
        )
        parsed_gains = parse_race_custom_peq_ui(real_resp)
        self.assertEqual(parsed_gains, [12.0, -4.71, -2.03, 1.68, 4.53])

    def test_autostart_cross_platform(self):
        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp)
            app_dir = base / "app"
            app_dir.mkdir()
            (app_dir / "main.py").write_text("# dummy", encoding="utf-8")
            (app_dir / "launch_windows_silent.vbs").write_text("' dummy", encoding="utf-8")
            (app_dir / "launch_linux.sh").write_text("#!/usr/bin/env bash\n", encoding="utf-8")

            # Windows command string
            win_cmd = build_windows_run_command(app_dir, minimized=True)
            self.assertIn("launch_windows_silent.vbs", win_cmd)
            self.assertIn("--minimized", win_cmd)

            # Linux XDG autostart lifecycle
            xdg = base / "xdg_config"
            self.assertFalse(is_autostart_enabled(platform="linux", xdg_config_home=xdg))
            self.assertTrue(set_autostart(True, minimized=True, app_dir=app_dir, platform="linux", xdg_config_home=xdg))
            self.assertTrue(is_autostart_enabled(platform="linux", xdg_config_home=xdg))
            entry = build_linux_desktop_entry(app_dir, minimized=True)
            self.assertIn("--minimized", entry)
            self.assertIn("X-GNOME-Autostart-enabled=true", entry)
            self.assertTrue(set_autostart(False, app_dir=app_dir, platform="linux", xdg_config_home=xdg))
            self.assertFalse(is_autostart_enabled(platform="linux", xdg_config_home=xdg))

            # macOS LaunchAgent plist lifecycle
            home = base / "mac_home"
            self.assertFalse(is_autostart_enabled(platform="darwin", home_dir=home))
            self.assertTrue(set_autostart(True, minimized=True, app_dir=app_dir, platform="darwin", home_dir=home))
            self.assertTrue(is_autostart_enabled(platform="darwin", home_dir=home))
            parsed = plistlib.loads(build_macos_launch_agent_plist(app_dir, minimized=True))
            self.assertEqual(parsed["Label"], "com.crusher.basscontrol")
            self.assertTrue(parsed["RunAtLoad"])
            self.assertIn("--minimized", parsed["ProgramArguments"])
            self.assertTrue(set_autostart(False, app_dir=app_dir, platform="darwin", home_dir=home))
            self.assertFalse(is_autostart_enabled(platform="darwin", home_dir=home))

    def test_dsp_bass_boost_and_3d_sound(self):
        sr = 48_000
        t = np.arange(2048, dtype=np.float32) / sr
        sine_45 = (0.35 * np.sin(2.0 * math.pi * 45.0 * t)).astype(np.float32)

        base_cfg = BassEngineConfig(control_mode=BassControlMode.MANUAL, threshold_db=-40.0, dsp_bass_boost=False)
        boost_cfg = BassEngineConfig(control_mode=BassControlMode.MANUAL, threshold_db=-40.0, dsp_bass_boost=True)
        spatial_cfg = BassEngineConfig(control_mode=BassControlMode.MANUAL, threshold_db=-40.0, spatial_3d_enabled=True)

        f_base = FrequencyBoostEngine(base_cfg).process_pcm(sine_45, sr, 100.0)
        f_boost = FrequencyBoostEngine(boost_cfg).process_pcm(sine_45, sr, 100.0)
        f_spatial = FrequencyBoostEngine(spatial_cfg).process_pcm(sine_45, sr, 100.0)
        self.assertGreaterEqual(f_boost.raw_target_level, f_base.raw_target_level)
        self.assertGreater(f_spatial.effective_release_ms, f_base.effective_release_ms)

        # Round-trip persistence of new fields
        roundtrip = BassEngineConfig.from_dict(
            BassEngineConfig(
                dsp_bass_boost=True,
                spatial_3d_enabled=True,
                start_at_launch=True,
                start_minimized=True,
            ).to_dict()
        )
        self.assertTrue(roundtrip.dsp_bass_boost)
        self.assertTrue(roundtrip.spatial_3d_enabled)
        self.assertTrue(roundtrip.start_at_launch)
        self.assertTrue(roundtrip.start_minimized)

        # Spatial controller safely toggles on all OS profiles
        for plat in ("win32", "darwin", "linux"):
            ctrl = DesktopSpatialAudioController(platform=plat)
            st_on = ctrl.set_enabled(True)
            self.assertTrue(st_on.enabled)
            st_off = ctrl.set_enabled(False)
            self.assertFalse(st_off.enabled)
            ctrl.cleanup()


if __name__ == "__main__":
    unittest.main()
