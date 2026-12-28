#!/usr/bin/env python3
"""Guard the CPU water query, Vulkan shader profile, and shared Studio clock."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
WATER_MATH = (ROOT / "app/src/main/java/com/ella/ai/WaterMath.kt").read_text(encoding="utf-8")
WATER_VERT = (ROOT / "app/src/main/shaders/water.vert").read_text(encoding="utf-8")
BRIDGE = (ROOT / "app/src/main/java/com/ella/ai/NativeEngineBridge.kt").read_text(encoding="utf-8")
ACTIVITY = (ROOT / "app/src/main/java/com/ella/ai/EngineStudioActivity.kt").read_text(encoding="utf-8")
NATIVE = (ROOT / "app/src/main/cpp/native_engine.cpp").read_text(encoding="utf-8")


def kotlin_waves():
    values = re.findall(r"floatArrayOf\(([^)]*)\)", WATER_MATH)
    return [[float(part.strip().removesuffix("f")) for part in row.split(",")] for row in values]


def shader_waves():
    values = re.findall(r"const vec4 W[0-4] = vec4\(([^)]*)\);", WATER_VERT)
    return [[float(part.strip()) for part in row.split(",")] for row in values]


class WaterShaderContractTest(unittest.TestCase):
    def test_wave_directions_amplitudes_and_wavelengths_match(self):
        cpu, gpu = kotlin_waves(), shader_waves()
        self.assertEqual(5, len(cpu))
        self.assertEqual(5, len(gpu))
        for index, (a, b) in enumerate(zip(cpu, gpu)):
            with self.subTest(wave=index):
                for component in range(4):
                    self.assertAlmostEqual(a[component], b[component], places=5)

    def test_wave_phase_speeds_match(self):
        cpu = kotlin_waves()
        gpu = [float(v) for v in re.findall(r"waveH\(p, W[0-4], t, ([0-9.]+) \* spd", WATER_VERT)]
        self.assertEqual(5, len(gpu))
        for index, (a, b) in enumerate(zip(cpu, gpu)):
            with self.subTest(wave=index):
                self.assertAlmostEqual(a[4], b, places=3)

    def test_sea_amplitude_and_speed_match(self):
        self.assertIn("val amp = safeSea * 3f", WATER_MATH)
        self.assertIn("val speed = 0.6f + 0.9f * safeSea", WATER_MATH)
        self.assertIn("float amp = u.seaState * 3.0", WATER_VERT)
        self.assertIn("float spd = mix(0.6, 1.5, u.seaState)", WATER_VERT)

    def test_tsunami_profile_constants_match(self):
        pairs = [
            ("TSUNAMI_DIR_X", r"TSUNAMI_DIRECTION = vec2\(([0-9.]+),"),
            ("TSUNAMI_DIR_Z", r"TSUNAMI_DIRECTION = vec2\([0-9.]+, ([0-9.]+)\)"),
            ("RIDGE_WIDTH", r"TSUNAMI_RIDGE_WIDTH = ([0-9.]+)"),
            ("TROUGH_WIDTH", r"TSUNAMI_TROUGH_WIDTH = ([0-9.]+)"),
            ("TROUGH_AHEAD", r"TSUNAMI_TROUGH_AHEAD = ([0-9.]+)"),
            ("TRAIN_SPAN", r"TSUNAMI_TRAIN_SPAN = ([0-9.]+)"),
        ]
        for name, pattern in pairs:
            a = re.search(rf"const val {name} = ([0-9.]+)f", WATER_MATH)
            b = re.search(pattern, WATER_VERT)
            self.assertIsNotNone(a, name)
            self.assertIsNotNone(b, name)
            self.assertAlmostEqual(float(a.group(1)), float(b.group(1)), places=5)

    def test_slope_step_matches_shader(self):
        self.assertIn("const e = SLOPE_STEP", WATER_MATH)
        self.assertIn("const val SLOPE_STEP = 0.02f", WATER_MATH)
        self.assertIn("float e = 0.02", WATER_VERT)

    def test_visual_lod_and_hull_depression_are_not_physics(self):
        self.assertIn("Render-only LOD", WATER_VERT)
        self.assertIn("Render-only hull depression", WATER_VERT)
        self.assertNotIn("raftInfluence", WATER_MATH)
        self.assertIn("near-field parity is exact at fade=1", WATER_VERT)

    def test_renderer_and_studio_use_one_explicit_water_clock(self):
        self.assertIn("simulationTime: Float", BRIDGE)
        self.assertIn("(System.nanoTime() - waterEpochNanos) / 1_000_000_000f", ACTIVITY)
        self.assertIn("(frameStart - waterEpochNanos) / 1_000_000_000f", ACTIVITY)
        self.assertIn("float g_waterTime = 0.0f", NATIVE)
        self.assertIn("uniforms.time = waterTime", NATIVE)
        self.assertNotIn("g_waterEpoch", NATIVE)


if __name__ == "__main__":
    unittest.main()
