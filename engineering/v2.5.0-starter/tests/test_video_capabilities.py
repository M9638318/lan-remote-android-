import unittest

from windows.video_capabilities import EncoderChoice, build_rawvideo_command, choose_encoder


class VideoCapabilityTests(unittest.TestCase):
    def test_prefers_hardware_when_available(self):
        choice = choose_encoder({"libx264", "h264_nvenc"})
        self.assertIsNotNone(choice)
        self.assertEqual(choice.name, "h264_nvenc")
        self.assertTrue(choice.hardware)

    def test_uses_software_fallback(self):
        choice = choose_encoder({"libx264"})
        self.assertEqual(choice.name, "libx264")
        self.assertFalse(choice.hardware)

    def test_returns_none_when_no_supported_encoder(self):
        self.assertIsNone(choose_encoder({"mpeg4"}))

    def test_low_latency_command_disables_b_frames(self):
        choice = EncoderChoice("libx264", False, "CPU")
        command = build_rawvideo_command("ffmpeg", choice, 1280, 720, 30, 8)
        self.assertIn("-bf", command)
        self.assertEqual(command[command.index("-bf") + 1], "0")
        self.assertIn("zerolatency", command)

    def test_rejects_odd_dimensions(self):
        with self.assertRaises(ValueError):
            build_rawvideo_command("ffmpeg", EncoderChoice("libx264", False, "CPU"), 1279, 720, 30, 8)


if __name__ == "__main__":
    unittest.main()
