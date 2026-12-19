import unittest

from tv_navigation import frame_times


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

    def test_no_render_data(self):
        self.assertEqual(list(frame_times("No process found")), [])
