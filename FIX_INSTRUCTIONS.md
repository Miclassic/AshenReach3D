# How to apply the polish fix

The automated push hit size limits. Do this once:

1. Download `scripts_main_POLISHED.gd` from the chat artifacts (or copy from the conversation).
2. Replace `scripts/main.gd` with that file (rename to `main.gd`).
3. Delete folder `scripts/parts/` if it exists.
4. Rebuild the APK via Actions.

## What the polish includes

- **Controls fixed** (no longer inverted): joystick up = character moves up on screen
- **Richer arena**: outer walls, columns with bases, debris, cover barriers, fog, dual lights, floating embers
- **VFX**: hit sparks, slash trails, nova ring + light, damage vignette, death shrink
- **Smoother animations**: walk cycle, attack wind-up/strike/recover
- Keyboard WASD for desktop testing

## Files

- `scripts_main_POLISHED.gd` — full polished game (recommended)
- `scripts_main_CONTROLS_FIXED.gd` — original + control fix only
- `scripts_main_ORIGINAL.gd` — backup of pre-fix original
