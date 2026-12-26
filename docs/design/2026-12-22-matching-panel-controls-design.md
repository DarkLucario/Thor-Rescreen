# Matching gamma controls on both panels

**Why:** what a user learns on one panel should work on the other. Approved 2026-12-22 (flat line).

**Problems found:** the Top graph ran bright to dark while its gray labels ran dark to bright, so labels
and gray calibration hit the wrong end. Top White did nothing on 86 of 99 steps, Bottom White on 39.

**Approaches:** a flat line of change from factory (picked: same drag feel at every gray), or rising
curves facing the same way (familiar, but dark grays react far more to the same drag).

**Design**
- One graph for both panels: dark left, bright right, up = brighter, height in slider units, factory = 75.
  Bottom level = 75 x tap / stock. Top level = 75 x stock / register (a lower register is brighter).
- One gray axis for both, half true gray and half Bottom point number, so crowded points stay touchable.
- A slider has the same share of effect at the same gray on both panels. Bottom's spacing is the
  reference, so Bottom results don't change unless sliders collide.
- When a slider runs into its neighbors they share the difference (isotonic fit) instead of it stopping.
- What the panel can't reach is shaded, and a point stuck there says so.
- Saved curves and profiles keep their exact panel values. 75 stays factory stock everywhere.

**Not a goal:** equal *visible* change for equal numbers. That needs light measurements.
