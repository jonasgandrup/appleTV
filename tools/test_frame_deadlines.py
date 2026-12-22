import unittest

from frame_deadlines import POINTS, completion_counts, report, timeline


class DeadlineTests(unittest.TestCase):
    def setUp(self):
        self.frame = {key: i * 1_000_000 for i, key in enumerate(POINTS, 1)}

    def test_deadline_is_per_frame_and_equal_is_on_time(self):
        for index, key in enumerate(POINTS[1:], 1):
            row = timeline(dict(self.frame, FrameDeadline=self.frame[key]))
            self.assertEqual(next(iter(POINTS[index+1:]), None), row["first_late"])
            self.assertEqual(index, row["budget_ms"])
            self.assertEqual(len(POINTS) - 1, sum(row["elapsed_ms"].values()))
        self.assertEqual("Vsync", timeline(dict(self.frame, FrameDeadline=1_000_001))["first_late"])

    def test_missing_reversed_and_sentinel_timestamps(self):
        frame = dict(self.frame, FrameDeadline=7_000_000)
        for key in frame:
            self.assertIsNone(timeline({k: v for k, v in frame.items() if k != key}))
            self.assertIsNone(timeline(dict(frame, **{key: 2**63 - 1})))
        self.assertIsNone(timeline(dict(frame, SyncStart=2)))
        self.assertIsNone(timeline(dict(frame, FrameDeadline=1_000_000)))

    def test_report_distinguishes_crossings_from_cumulative_counts(self):
        rows = [timeline(dict(self.frame, FrameDeadline=d)) for d in (1_500_000, 3_000_000, 11_000_000)]
        text = report(rows + [None])
        self.assertIn("3/4, on time 1", text)
        self.assertEqual(["AnimationStart", "1.00", "1", "2"], text.splitlines()[4].split())
        self.assertEqual(["FrameCompleted", "1.00", "0", "2"], text.splitlines()[-1].split())

    def test_completion_markers_are_independent_and_not_additive(self):
        frame = dict(self.frame, FrameDeadline=10_000_000)
        frames = [dict(frame, GpuCompleted=gpu, SwapBuffersCompleted=swap)
                  for gpu, swap in [(11_000_000, 10_000_000), (10_000_000, 11_000_000),
                                    (11_000_000, 11_000_000), (0, 11_000_000),
                                    (10_000_000, 10_000_000), (11_000_000, 9_000_000)]]
        frames += [frame, dict(frames[0], FrameDeadline=11_000_000)]
        self.assertEqual(dict(on_time=1, gpu_only=1, swap_only=1, both_late=1, unknown=4),
                         completion_counts(frames))
