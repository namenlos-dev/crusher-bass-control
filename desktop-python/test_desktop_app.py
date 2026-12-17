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
from models import (
    DEFAULT_CONTROL_FREQUENCIES_HZ,
    AppLanguage,
    AutoBassProfile,
    BassControlMode,
    BassEngineConfig,
    FrequencyControlPoint,
)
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
        quiet_wave = (0.02 * np.sin(2.0 * math.pi * 65.0 * t)).astype(np.float32)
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

    def test_preset_import_export_and_validation(self):
        from models import (
            BassPreset,
            export_preset_json,
            export_preset_share_code,
            import_preset_from_string,
        )
        from profile_wizard import build_wizard_config

        w_cfg = build_wizard_config(BassEngineConfig(), "KICK", "CLARITY", 70)
        preset = BassPreset(id="p1", name="Personal Kick", config=w_cfg, is_built_in=False)

        code = export_preset_share_code(preset)
        self.assertTrue(code.startswith("CRUSHER1:"))
        parsed_code, err1 = import_preset_from_string(code)
        self.assertIsNone(err1)
        self.assertIsNotNone(parsed_code)
        self.assertEqual(parsed_code.name, "Personal Kick")
        self.assertEqual(len(parsed_code.config.control_points), 10)
        self.assertAlmostEqual(parsed_code.config.attack_ms, w_cfg.attack_ms, places=1)

        js = export_preset_json(preset)
        parsed_json, err2 = import_preset_from_string(js)
        self.assertIsNone(err2)
        self.assertIsNotNone(parsed_json)
        self.assertEqual(parsed_json.name, "Personal Kick")

        # Reject invalid payloads cleanly
        bad1, e1 = import_preset_from_string("")
        self.assertIsNone(bad1)
        self.assertIsNotNone(e1)
        bad2, e2 = import_preset_from_string("CRUSHER1:@@@invalid@@@")
        self.assertIsNone(bad2)
        self.assertIsNotNone(e2)
        bad3, e3 = import_preset_from_string('{"schemaVersion":99,"type":"wrong","name":"","controlPoints":[]}')
        self.assertIsNone(bad3)
        self.assertIsNotNone(e3)

    def test_haptic_safety_limiter_battery_scaling_and_media_context(self):
        from system_media import SystemMediaController

        sr = 48_000
        t = np.arange(2048, dtype=np.float32) / sr
        extreme_sub = (0.95 * np.sin(2.0 * math.pi * 35.0 * t)).astype(np.float32)
        cfg = BassEngineConfig(
            control_points=[FrequencyControlPoint(hz, 100.0) for hz in DEFAULT_CONTROL_FREQUENCIES_HZ],
            control_mode=BassControlMode.MANUAL,
            threshold_db=-40.0,
            haptic_protection_enabled=True,
        )
        eng = FrequencyBoostEngine(cfg)
        frame = None
        for i in range(35):
            frame = eng.process_pcm(extreme_sub, sr, 1000.0 + i * 40.0)
        self.assertLessEqual(frame.target_level, 86)

        eng.set_battery_percent(10)
        self.assertLess(eng.low_battery_scale_factor(), 0.70)
        for i in range(15):
            frame = eng.process_pcm(extreme_sub, sr, 2500.0 + i * 40.0)
        self.assertLessEqual(frame.target_level, 65)

        self.assertEqual(SystemMediaController.classify_app_name("Spotify.exe"), "MUSIC")
        self.assertEqual(SystemMediaController.classify_app_name("vlc.exe"), "VIDEO")
        self.assertEqual(SystemMediaController.classify_app_name("Discord.exe"), "VOICE")

    def test_plugin_ast_codec_validation_and_safe_runtime(self):
        from models import (
            PluginBlock,
            PluginRule,
            PluginTrigger,
            export_plugin_json,
            export_plugin_share_code,
            import_plugin_from_string,
        )
        from plugin_engine import PluginActionHost, PluginRuntimeEngine, PluginRuntimeState

        rule = PluginRule(
            id="plugin_party",
            name="Party Boost",
            enabled=True,
            trigger=PluginTrigger(kind="VOICE_PHRASE", phrase="party mode"),
            blocks=[
                PluginBlock(
                    id="c1",
                    type="CYCLE_PRESETS",
                    preset_names=["Club Punch", "Kinomodus"],
                ),
                PluginBlock(
                    id="if1",
                    type="IF_ELSE",
                    condition_kind="BATTERY_BELOW",
                    condition_int=25,
                    then_blocks=[
                        PluginBlock(id="t1", type="AUDIO_FEEDBACK", feedback_kind="TTS", message="Low battery")
                    ],
                    else_blocks=[
                        PluginBlock(id="e1", type="ADJUST_PARAMETER", param_target="THRESHOLD_DB", delta=-3.0)
                    ],
                ),
            ],
        )

        # Round-trip Share Code & JSON
        code = export_plugin_share_code(rule)
        self.assertTrue(code.startswith("CRUSHER_PLUGIN1:"))
        from_code = import_plugin_from_string(code)
        self.assertEqual(from_code.name, "Party Boost")
        self.assertEqual(len(from_code.blocks), 2)

        raw_json = export_plugin_json(rule)
        from_json = import_plugin_from_string(raw_json)
        self.assertEqual(from_json.trigger.phrase, "party mode")

        # Strict validation rejects malformed share codes, bad schema versions, invalid block types
        for bad in (
            "CRUSHER_PLUGIN1:!!!invalid!!!",
            '{"schemaVersion":99,"type":"crusher_plugin","trigger":{},"blocks":[]}',
            '{"schemaVersion":1,"type":"crusher_plugin","name":"Bad","trigger":{"kind":"VOICE_PHRASE","phrase":""},"blocks":[]}',
            '{"schemaVersion":1,"type":"crusher_plugin","name":"Bad","trigger":{"kind":"ON_CONNECT"},"blocks":[{"type":"HACK_NODE"}]}',
        ):
            with self.assertRaises(Exception):
                import_plugin_from_string(bad)

        # Safe runtime execution (cycle, IF/ELSE, step limit, battery drop)
        events = []

        class _MockHost(PluginActionHost):
            def get_state(self):
                return PluginRuntimeState(active_preset_name="Linear", is_bass_active=True, battery_percent=80, media_category="MUSIC")

            def apply_preset_by_name(self, preset_name):
                events.append(f"preset:{preset_name}")

            def adjust_parameter(self, param_target, delta):
                events.append(f"adj:{param_target}:{int(delta)}")

            def play_audio_feedback(self, feedback_kind, message):
                events.append(f"fb:{feedback_kind}")

        rt = PluginRuntimeEngine(_MockHost(), max_steps_per_run=5, sleep_fn=lambda _s: None)
        self.assertEqual(len(rt.match_voice_rules([rule], "enable party mode please")), 1)
        res1 = rt.execute_rule(rule)
        self.assertFalse(res1.stopped_by_step_limit)
        self.assertEqual(events, ["preset:Club Punch", "adj:THRESHOLD_DB:-3"])

        events.clear()
        rt.execute_rule(rule)
        self.assertEqual(events, ["preset:Kinomodus", "adj:THRESHOLD_DB:-3"])

        # Step cap enforcement
        long_rule = PluginRule(
            id="rule_cap",
            name="Long",
            enabled=True,
            trigger=PluginTrigger(kind="ON_CONNECT"),
            blocks=[PluginBlock(id=f"b{i}", type="ADJUST_PARAMETER", param_target="BAND_0", delta=1.0) for i in range(12)],
        )
        res_cap = rt.execute_rule(long_rule)
        self.assertTrue(res_cap.stopped_by_step_limit)
        self.assertEqual(res_cap.executed_steps, 5)

        # Battery drop trigger hysteresis
        bat_rule = PluginRule(
            id="rule_bat",
            name="LowBat",
            enabled=True,
            trigger=PluginTrigger(kind="BATTERY_BELOW", threshold_percent=20),
            blocks=[],
        )
        self.assertEqual(len(rt.match_battery_drop_rules([bat_rule], 22, 18)), 1)
        self.assertEqual(len(rt.match_battery_drop_rules([bat_rule], 18, 15)), 0)

    def test_multi_preset_pack_qr_persistence_and_system_info_variables(self):
        from models import (
            BUILTIN_PRESETS,
            PluginBlock,
            PluginRule,
            PluginTrigger,
            PresetStorage,
            export_presets_json,
            export_presets_share_code,
            import_presets_from_string,
        )
        from plugin_engine import PluginActionHost, PluginRuntimeEngine, PluginRuntimeState
        from qr_util import encode_qr_matrix

        # 1. Multi-preset pack export/import & QR matrix generation
        chosen = BUILTIN_PRESETS[:2]
        pack_code = export_presets_share_code(chosen)
        self.assertTrue(pack_code.startswith("CRUSHER_PACK1:"))
        parsed_pack, err = import_presets_from_string(pack_code)
        self.assertIsNone(err)
        self.assertEqual(len(parsed_pack), 2)
        self.assertEqual(parsed_pack[0].name, chosen[0].name)

        pack_json = export_presets_json(chosen)
        parsed_json, err_j = import_presets_from_string(pack_json)
        self.assertIsNone(err_j)
        self.assertEqual(len(parsed_json), 2)

        single_code = export_presets_share_code([chosen[0]])
        qr_mat = encode_qr_matrix(single_code)
        self.assertGreaterEqual(len(qr_mat), 21)
        self.assertEqual(len(qr_mat), len(qr_mat[0]))

        # 2. Full persistence round-trip & applying_preset_tuning preservation
        with tempfile.TemporaryDirectory() as tmp:
            st = PresetStorage(base_dir=Path(tmp))
            cfg = st.load_active_config()
            cfg.haptic_protection_enabled = True
            cfg.auto_context_enabled = True
            cfg.context_preset_map = {"MUSIC": chosen[0].id}
            cfg.minimize_to_tray_on_close = False
            merged = cfg.applying_preset_tuning(chosen[1].config)
            self.assertTrue(merged.haptic_protection_enabled)
            self.assertTrue(merged.auto_context_enabled)
            self.assertEqual(merged.context_preset_map.get("MUSIC"), chosen[0].id)
            self.assertFalse(merged.minimize_to_tray_on_close)

            st.save_active_config(merged, chosen[1].id)
            st.save_voice_control_enabled(True)
            reloaded = PresetStorage(base_dir=Path(tmp))
            r_cfg = reloaded.load_active_config()
            self.assertTrue(r_cfg.haptic_protection_enabled)
            self.assertTrue(r_cfg.auto_context_enabled)
            self.assertFalse(r_cfg.minimize_to_tray_on_close)
            self.assertTrue(reloaded.load_voice_control_enabled())

        # 3. Nested IF/ELSE + System Info variables (time between overnight, device battery, foreground app)
        spoken = []
        notifs = []

        class _SysHost(PluginActionHost):
            def get_state(self):
                return PluginRuntimeState(
                    active_preset_name="Club Punch",
                    is_bass_active=True,
                    battery_percent=65,
                    media_category="MUSIC",
                    current_time="23:15",
                    current_date="2026-12-17",
                    device_battery_percent=14,
                    is_device_charging=False,
                    foreground_app="Spotify",
                )

            def play_audio_feedback(self, feedback_kind, message):
                spoken.append(message)

            def show_notification(self, title, message):
                notifs.append(f"{title}|{message}")

        nested = PluginRule(
            id="rule_nested_sys",
            name="Night Battery Check",
            enabled=True,
            trigger=PluginTrigger(kind="ON_CONNECT"),
            blocks=[
                PluginBlock(
                    id="if_time",
                    type="IF_ELSE",
                    condition_kind="TIME_BETWEEN",
                    condition_value="22:00",
                    condition_value_2="07:00",
                    then_blocks=[
                        PluginBlock(
                            id="if_bat",
                            type="IF_ELSE",
                            condition_kind="DEVICE_BATTERY_BELOW",
                            condition_int=20,
                            then_blocks=[
                                PluginBlock(
                                    id="tts_1",
                                    type="AUDIO_FEEDBACK",
                                    feedback_kind="TTS",
                                    message="It is {time}, laptop battery is {device_battery}%, app {foreground_app}",
                                )
                            ],
                        )
                    ],
                ),
                PluginBlock(
                    id="if_app",
                    type="IF_ELSE",
                    condition_kind="FOREGROUND_APP_IS",
                    condition_value="Spotify",
                    then_blocks=[
                        PluginBlock(
                            id="n_1",
                            type="SHOW_NOTIFICATION",
                            title="{active_preset}",
                            message="Headset {headset_battery}% Bass {bass_state}",
                        )
                    ],
                ),
            ],
        )
        rt = PluginRuntimeEngine(_SysHost(), sleep_fn=lambda _s: None)
        rt.execute_rule(nested)
        self.assertEqual(spoken, ["It is 23:15, laptop battery is 14%, app Spotify"])
        self.assertEqual(notifs, ["Club Punch|Headset 65% Bass ON"])


if __name__ == "__main__":
    unittest.main()
