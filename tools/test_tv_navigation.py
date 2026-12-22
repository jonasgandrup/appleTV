import unittest

from tv_navigation import frame_times


class EmulatorGuardTest(unittest.TestCase):
    def test_direct_benchmark_calls_stop_before_modifying_a_real_tv(self):
        from unittest.mock import patch
        from tv_navigation import APK, benchmark, main, measure_launches, test_wake

        for run, args in [(main, ()), (benchmark, ("candidate", APK)),
                          (measure_launches, (APK.parent,)), (test_wake, ())]:
            for prop in ("", "0"):
                with self.subTest(run=run.__name__, prop=prop), patch(
                    "tv_navigation.adb", return_value=prop.encode()
                ) as adb:
                    with self.assertRaisesRegex(RuntimeError, "Atrium Home Button"):
                        run(*args)
                    adb.assert_called_once_with("shell", "getprop ro.kernel.qemu")

    def test_allows_emulator(self):
        from unittest.mock import patch
        from tv_navigation import require_emulator

        with patch("tv_navigation.adb", return_value=b"1\n"):
            require_emulator()


class BenchmarkOrderTest(unittest.TestCase):
    def test_alternates_only_paired_runs_and_keeps_labels_with_their_apks(self):
        from pathlib import Path
        from tempfile import TemporaryDirectory
        from tv_navigation import APK, build_order
        with TemporaryDirectory() as root:
            comparison = Path(root) / "base.apk"
            candidate = ("candidate", APK)
            base = ("base", comparison)
            self.assertEqual([candidate], build_order(comparison, 2))
            comparison.touch()
            self.assertEqual([base, candidate], build_order(comparison, 1))
            self.assertEqual([candidate, base], build_order(comparison, 2))
            prior = comparison.parent / "previous" / comparison.name
            prior.parent.mkdir()
            prior.touch()
            previous = ("previous", prior)
            self.assertEqual([base, candidate, previous], build_order(comparison, 1))
            self.assertEqual([previous, candidate, base], build_order(comparison, 2))


class ContentTimesTest(unittest.TestCase):
    def test_counts_from_the_last_time_a_landmark_changed(self):
        from tv_navigation import content_times
        blank, other, done = bytes(40), bytes([90] * 40), bytes([200] * 40)
        nearly = bytes([197] * 40)
        frames = [blank, done, other, nearly, done]
        samples = [(1_000_000 * (10 + i), {"tile": f, "still": done}) for i, f in enumerate(frames)]
        # A match that is later replaced doesn't count. A finished fade does.
        self.assertEqual({"tile": 8.0, "still": 5.0}, content_times(5_000_000, samples))


class PosterTimesTest(unittest.TestCase):
    def test_uses_only_the_opens_after_its_own_launch(self):
        from tv_navigation import poster_times
        log = """ 100.000  1  1 I AtriumStartup: launch-x-1
 100.500  2  2 I AtriumFixture: Poster read 1
 200.000  3  3 I AtriumStartup: launch-x-2
 200.750  4  4 I AtriumFixture: Poster read 1
 200.800  4  4 I AtriumFixture: Poster read 4
 200.810  4  4 I AtriumFixture: Poster read 6
 200.900  4  4 I AtriumFixture: Poster read 5
 201.900  4  4 I AtriumFixture: Poster read 2
 202.900  4  4 I AtriumFixture: Poster read 5
"""
        self.assertEqual(900, poster_times(log, "launch-x-2"))
        self.assertIsNone(poster_times(log.replace("read 6", "read 3"), "launch-x-2"))
        self.assertIsNone(poster_times(log, "launch-x-3"))


class FrameTimesTest(unittest.TestCase):
    def test_selects_unflagged_completed_frames_by_column_name(self):
        dump = """Stats since: 345ns
---PROFILEDATA---
Flags,FrameTimelineVsyncId,IntendedVsync,Vsync,FrameCompleted,
0,89,5000000,6000000,21000000,
1,90,6000000,7000000,30000000,
0,91,8000000,9000000,9223372036854775807,
0,92,9000000,9000000,0,
---PROFILEDATA---
Flags,IntendedVsync,FrameCompleted,
0,30000000,63500000,
"""
        self.assertEqual(list(frame_times(dump)), [16.0, 33.5])

    def test_rejects_stale_frames_and_invalid_fence_timestamps(self):
        dump = """Uptime: 56871 Realtime: 56871
Stats since: 52728657423ns
Flags,IntendedVsync,FrameCompleted,
0,50000000000,53100000000,
0,53000000000,54500000000,
0,55565300766,3177640946326302673,
"""
        self.assertEqual(list(frame_times(dump)), [1500.0])

    def test_no_render_data(self):
        self.assertEqual(list(frame_times("No process found")), [])


class PresentationTest(unittest.TestCase):
    def test_remote_timings_include_queueing_and_require_complete_key_pairs(self):
        from display_pacing import key_timings
        row = dict(key_ns="1000000", delivered_ns="3000000", presented_ns="31000000", events="2")
        self.assertEqual([(2, 28, 30)] * 14, key_timings([row] * 14))
        self.assertIsNone(key_timings([row] * 13))
        for bad in [dict(events="1"), dict(presented_ns="[NULL]"), dict(delivered_ns="1")]:
            self.assertIsNone(key_timings([row] * 13 + [dict(row, **bad)]))

    def test_remote_comparison_omits_incomplete_trials(self):
        from display_pacing import compare_trials
        trial = (20, 50, 60, 2, 30, 120, 180)
        paired = {"base": [trial], "candidate": [trial[:5] + (90, 150)]}
        self.assertIn("| Key to frame median (ms) | 120.00 | 90.00 | -25.0% |", compare_trials(paired))
        paired["base"] = [trial[:5]]
        self.assertNotIn("Key to frame", " ".join(compare_trials(paired)))


    def test_render_cost_counts_repeated_layers_and_ignores_missing_driver_data(self):
        from display_pacing import render_cost
        rows = [
            {"name": "Drawing 123", "calls": "2"},
            {"name": "glDrawArrays encode", "calls": "9"},
            {"name": "glDrawElementsOffset encode", "calls": "1"},
            {"name": "drawLayer [graphicsLayer] 300.0 x 100.0", "calls": "3"},
            {"name": "drawLayer [graphicsLayer] 100 x 100", "calls": "1"},
        ]
        self.assertIsNone(render_cost(rows))
        rows.append({"name": "rcCreateSyncKHR encode", "calls": "2", "elapsed_ns": "3000000"})
        self.assertEqual((5.0, 50.0, 1.5), render_cost(rows))

    def test_trial_medians_include_slow_runs_and_preserve_change_direction(self):
        from display_pacing import compare_trials
        base = [(20, 50, 60, 2, 30)] * 3
        candidate = [(22, 45, 54, 2, 27), (10, 100, 120, 4, 60), (25, 40, 50, 1, 25)]
        lines = compare_trials({"base": base, "candidate": candidate})
        self.assertIn("| FPS | 20.00 | 22.00 | +10.0% |", lines)
        self.assertIn("| p95 gap (ms) | 60.00 | 54.00 | -10.0% |", lines)
        self.assertEqual([], compare_trials({"base": base, "candidate": candidate[:1]}))

    def test_long_stalls_are_included_in_rate_and_worst_gap(self):
        from display_pacing import pacing
        count, fps, median, _, worst = pacing([0, 20_000_000, 40_000_000, 500_000_000])
        self.assertEqual((count, fps, median, worst), (3, 6.0, 20.0, 460.0))

    def test_compare_screens_reports_differences_and_skips_standalone_builds(self):
        from display_pacing import compare_screens
        from pathlib import Path
        from tempfile import TemporaryDirectory
        with TemporaryDirectory() as root:
            results = Path(root)
            self.assertEqual([], compare_screens(results))
            for build in ("base", "candidate"):
                (results / build).mkdir()
                for name in ("below", "grid", "return-0", "return-1"):
                    (results / build / f"{name}.png").write_bytes(b"fixture")
            (results / "candidate/grid.png").write_bytes(b"different")
            lines = compare_screens(results)
            self.assertIn("| grid | Review artifact |", lines)
            self.assertIn("| return-0 | Yes |", lines)


class SettingsNavigationTest(unittest.TestCase):
    def test_short_final_row_stops_at_settings(self):
        import xml.etree.ElementTree as ET
        from tv_navigation import settings_direction

        def move(x, y, selected=False):
            grid = ET.Element("hierarchy")
            focus = ET.SubElement(grid, "node", focused="true", bounds=f"[{x},{y}][{x+260},{y+156}]")
            ET.SubElement(focus if selected else grid, "node", {
                "content-desc": "Settings", "bounds": "[380,752][640,908]"
            })
            return settings_direction(grid)

        self.assertEqual("22", move(80, 752))
        self.assertEqual("21", move(1580, 496))
        self.assertEqual("20", move(380, 496))
        self.assertIsNone(move(380, 752, True))


class DockTimingTest(unittest.TestCase):
    def test_wall_intervals_sum_to_completion_despite_column_order(self):
        from measure_dock import frame_stages
        from tv_navigation import frame_records
        dump = ("Flags,SyncStart,IntendedVsync,HandleInputStart,FrameCompleted,SyncQueued,\n"
                "0,11000000,1000000,4000000,30000000,9000000,\n")
        frame, = frame_records(dump)
        self.assertEqual(dict(before_input=3, ui=5, sync_wait=2, render_to_completion=19),
                         frame_stages(frame))
        frame["SyncStart"] = 8000000
        self.assertIsNone(frame_stages(frame))
        del frame["SyncStart"]
        self.assertIsNone(frame_stages(frame))


    def test_lateness_uses_each_deadline_and_skips_missing_or_invalid_values(self):
        from measure_dock import deadline_counts
        frame = dict(IntendedVsync=10, HandleInputStart=20, SyncQueued=40,
                     SyncStart=50, FrameCompleted=100)
        rows = [dict(frame, FrameDeadline=d) for d in (0, 15, 20, 45, 110, 2**63 - 1)]
        self.assertEqual(dict(known=4, late_at_input=1, late_at_sync_queue=2),
                         deadline_counts([frame, *rows]))

    def test_pass_rate_includes_stalls_and_uses_presentations_only(self):
        from measure_dock import pass_record
        record = pass_record([20, 20, 20, 20, 420], 2, 6, [9] * 6, [], {})
        self.assertEqual(10.0, record["fps"])
        self.assertEqual(420, record["presentation_gaps_ms"][-1])
        self.assertEqual([9] * 6, record["hwui_ms"])

    def test_rapid_pass_uses_one_balanced_burst_and_separate_frame_history(self):
        from unittest.mock import patch
        import measure_dock as dock

        latency = "16666666\n" + "".join(f"0 {ms * 1000000} 0\n" for ms in range(10, 140, 16))
        dump = ("Stats since: 10000000ns\nJanky frames: 2\nTotal frames rendered: 7\n"
                "Flags,IntendedVsync,FrameCompleted\n" +
                "".join(f"0,{ms * 1000000},{(ms + 8) * 1000000}\n" for ms in range(26, 130, 16)))
        replies = [dock.APP, dock.LAYER + "9", "", "", latency + "FRAMESTATS\n" + dump, dock.APP]
        with patch.object(dock, "shell", side_effect=replies) as shell, patch.object(dock.time, "sleep"):
            gaps, missed, count, frames, stages, deadlines = dock.measure("emulator-5554", rapid=True)
        self.assertEqual([None] * 7, stages)
        self.assertEqual(0, deadlines["known"])
        self.assertIn('window displays', shell.call_args_list[0].args[1])
        self.assertEqual(shell.call_args_list[3].args[1], "cmd input keyevent" + " 22 22 21 21" * 3)
        self.assertEqual((gaps, missed, count, frames), ([16] * 7, 2, 7, [8] * 7))

    def test_continuous_pass_only_shortens_the_hardware_pause(self):
        from unittest.mock import patch
        import measure_dock as dock

        def command(continuous):
            replies = [dock.APP, dock.LAYER + "9", TimeoutError()]
            with patch.object(dock, "shell", side_effect=replies) as shell:
                with self.assertRaises(TimeoutError):
                    dock.measure("tv", continuous=continuous)
                return shell.call_args.args[1]

        regular = command(False)
        self.assertIn("for key in 22 22 21 21", regular)
        self.assertIn("sleep 0.26;", regular)
        self.assertEqual(regular.replace("sleep 0.26;", "sleep 0.10;"), command(True))

    def test_rapid_vertical_round_trip(self):
        from unittest.mock import patch
        import measure_dock as dock

        with patch.object(dock, "shell") as shell, patch.object(dock.time, "sleep"):
            dock.burst("emulator-5554", vertical=True)
        shell.assert_called_once_with("emulator-5554", "cmd input keyevent" + " 20 20 19 19" * 3)

    def test_excludes_old_and_pending_frames_and_keeps_stalls(self):
        from measure_dock import display_gaps
        latency = "16683333\n" + "".join(
            f"0 {ms * 1000000} 0\n" for ms in [0, 10, 20, 36, 52, 420, 436, 452]
        ) + "0 9223372036854775807 0\n"
        self.assertEqual(display_gaps(10000000, latency), [16, 16, 368, 16, 16])

    def test_rejects_empty_or_wrapped_history(self):
        from measure_dock import display_gaps
        for n in [0, 127]:
            latency = "16683333\n" + "".join(f"0 {i + 1} 0\n" for i in range(n))
            with self.assertRaises(ValueError):
                display_gaps(0, latency)

class ProgramNavigationTest(unittest.TestCase):
    def test_poster_counts_require_real_updates_and_a_working_probe(self):
        from tv_navigation import poster_reads
        log = "load-base\nPoster read 1\nstart-base\nUpdated advance rows=6\nUpdated reset rows=6\n"
        self.assertEqual(0, poster_reads(log, "start-base"))
        self.assertEqual(2, poster_reads(log + "Poster read 1\nPoster read 2", "start-base"))
        for bad in ("Poster read 1\n" + log.replace("Poster read 1", ""), log[14:], log.replace("rows=6", "rows=0"), log.replace("start-base", "old")):
            with self.assertRaises(RuntimeError):
                poster_reads(bad, "start-base")

    def test_reads_only_the_focused_program(self):
        import xml.etree.ElementTree as ET
        from tv_navigation import focused_sample

        tree = ET.fromstring("""<hierarchy>
            <node content-desc="Atrium sample 1"/>
            <node focused="true"><node content-desc="Atrium sample 4, TV, 40 min left"/></node>
        </hierarchy>""")
        self.assertEqual(4, focused_sample(tree))
        tree[1].set("focused", "false")
        self.assertIsNone(focused_sample(tree))
        tree[0].set("focused", "true")
        self.assertEqual(1, focused_sample(tree))


class ProfilerTest(unittest.TestCase):
    def test_recording_is_independent_of_performance_mode(self):
        import xml.etree.ElementTree as ET
        from tv_navigation import recording_state

        for mode, recorder in [("Off", "On"), ("On", "Off"), ("Off", "Off")]:
            tree = ET.Element("hierarchy")
            for label in ["Performance Mode", mode, "Record Home performance", recorder]:
                ET.SubElement(tree, "node", text=label)
            self.assertEqual(recorder, recording_state(tree))


class LaunchTimeTest(unittest.TestCase):
    def test_only_times_a_cold_launcher_activity(self):
        from tv_navigation import cold_start_ms
        output = "Status: ok\nLaunchState: COLD\nActivity: app.lumen.launcher/.MainActivity\nTotalTime: 630"
        self.assertEqual(630, cold_start_ms(output))
        for bad in [output.replace("COLD", "WARM"), output.replace("630", "0"),
                    output.replace("app.lumen.launcher", "com.android.permissioncontroller")]:
            self.assertIsNone(cold_start_ms(bad))

    def test_ignores_fully_drawn_from_a_previous_process(self):
        from tv_navigation import fully_drawn_ms
        prior = "Fully drawn app.lumen.launcher/.MainActivity: +405ms\n"
        self.assertIsNone(fully_drawn_ms(prior + "launch-2", "launch-2"))
        self.assertEqual(405, fully_drawn_ms("launch-1\n" + prior, "launch-1"))
        log = prior + "launch-2\nFully drawn app.lumen.launcher/.MainActivity: +1s072ms"
        self.assertEqual(1072, fully_drawn_ms(log, "launch-2"))


class RegressionTest(unittest.TestCase):
    def test_requires_both_relative_and_absolute_regressions(self):
        from tv_regressions import regressed
        self.assertFalse(regressed("Remote median", 30, 35))
        self.assertFalse(regressed("Remote median", 200, 210))
        self.assertTrue(regressed("Remote median", 80, 88))
        self.assertFalse(regressed("Remote median", 90, 70))

    def test_missing_cold_launch_fails_before_comparing(self):
        from pathlib import Path
        from tempfile import TemporaryDirectory
        from tv_regressions import metrics
        with TemporaryDirectory() as root:
            for index in range(1, 6):
                (Path(root) / f"launch-{index}.txt").write_text("Status: error")
            with self.assertRaisesRegex(ValueError, "cold launch"):
                metrics(Path(root))

    def test_held_remote_focus_uses_center_of_scaled_tile(self):
        from tv_navigation import dock_column
        self.assertEqual(0, dock_column('<root><node focused="true" bounds="[70,730][350,910]"/></root>'))
        self.assertEqual(5, dock_column('<root><node focused="true" bounds="[1580,730][1840,910]"/></root>'))
        with self.assertRaises(RuntimeError):
            dock_column("<root/>")


class DockTransitionTest(unittest.TestCase):
    def test_isolated_moves_keep_early_drops_and_exclude_time_between_presses(self):
        from measure_vertical import intervals, move_record

        history = "Stats since: 100ns\n16683333\n" + "".join(
            f"0 {ms * 1000000} 0\n" for ms in (10, 43, 60, 1010, 1026, 1059)
        )
        down, up = intervals(history)
        self.assertEqual([33, 17], down)
        self.assertEqual([16, 33], up)
        self.assertEqual([1], move_record(down, 16.68)["late_intervals"])
        self.assertEqual([2], move_record(up, 16.68)["late_intervals"])
        self.assertEqual([], move_record([16.68] * 14, 16.68)["late_intervals"])

    def test_out_of_order_presentations_cannot_inflate_fps(self):
        from measure_vertical import intervals
        with self.assertRaisesRegex(SystemExit, "Unordered"):
            intervals("Stats since: 100ns\n16683333\n0 400 0\n0 300 0")

    def test_dock_json_separates_warm_up_and_labels_both_directions(self):
        import json
        import runpy
        from pathlib import Path
        from tempfile import TemporaryDirectory
        from unittest.mock import patch

        def latency(times):
            return "Stats since: 0ns\n16683333\n" + "".join(f"0 {ms * 1000000} 0\n" for ms in times)

        calls = ["16683333"]
        for stamps in [(10, 43, 76, 1000, 1017, 1034), (10, 27, 44, 1000, 1017, 1050)]:
            calls.extend(["app.lumen.launcher", "app.lumen.launcher/app.lumen.launcher.MainActivity#42",
                          latency(stamps)])
        with TemporaryDirectory() as root:
            output = Path(root) / "dock.json"
            args = ["measure_vertical.py", "sample-tv", "--dock", "--warm-up", "--runs", "1",
                    "--json", str(output)]
            with patch("sys.argv", args), patch("subprocess.check_output", side_effect=calls), patch("builtins.print"):
                runpy.run_module("measure_vertical", run_name="__main__")
            data = json.loads(output.read_text())
            self.assertEqual(16683333, data["refresh_ns"])
            self.assertEqual([1, 2], data["warm_up"]["Dock to Continue"]["late_intervals"])
            self.assertEqual(1, len(data["passes"]))
            measured = data["passes"][0]
            self.assertEqual([], measured["Dock to Continue"]["late_intervals"])
            self.assertEqual([2], measured["Continue to dock"]["late_intervals"])
            self.assertNotIn("sample-tv", output.read_text())
