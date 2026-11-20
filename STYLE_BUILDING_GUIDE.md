# Making a building style

Start from a preset, set the footprint size, choose how wings can grow, then compare previews.

## 1. Pick a starting point

In **Generate Buildings**, choose Residential, Commercial or Industrial, choose display units, and click **New style…**. In the editor, choose a starting preset and click **Use starting point**. This replaces the unsaved settings but keeps the name and description you entered. Existing saved styles are not overwritten unless you explicitly edit and save them.

Use these starting points for different building patterns.

| Building pattern | Start from | What to emphasize |
| --- | --- | --- |
| Small-town Indiana | American suburban — restrained | Many simple bodies, occasional substantial L wings, few angled sections. |
| Urban Germany | Modern European detached, or European terraces — frontage-led | Compact bodies and restrained details. Choose terraces when shared walls are important. |
| Small-town Luxembourg | Luxembourg-inspired detached — varied, or expanded over time | Keep simple buildings in the mix. Add substantial side/rear sections; use angled wings selectively. Choose terraces separately for attached streets. |
| Thun, Switzerland | Modern European detached for residential; offices/compound buildings or industrial halls for larger sites | Use the relevant category for each run. Large commercial/industrial sections should carry the shape rather than numerous small cuts. |

Preview the resulting street and tune the style to your own area.

## 2. Set the preferred size first

Open **1 Size & character → Target building size**. **Preferred footprint area** is the ground area of one finished building, including wings and subtracting enclosed courtyard holes. It is not floor area summed across storeys. Fields show square metres or square feet according to the chosen display units.

- **Target** tries to stay inside the preferred range, then permits the configured flexibility if fitting attempts fail. With 100–200 m² and 15% flexibility, the accepted allowance is 85–230 m². This is the default for new compound starting presets.
- **Strict** never emits outside the preferred range. Existing saved styles retain this behavior unless you change it.
- **Advanced → Area limits & fitting** offers optional absolute area boundaries; zero means no additional boundary. Those boundaries, lot boundaries, obstacles, setbacks, and maximum width/depth remain firm in Target mode.
- **Uniform** samples evenly across the preferred range; **Triangular** favors its middle.

The **2% precision around a sampled target** is a different setting from size flexibility. Usually leave it alone. It does not make the entire preferred range hard or soft.

For body proportions, use **Edit body proportions…** or **7 Body forms**. Depth/frontage 0.5 is broad and shallow, 1 is roughly square, and 2 is narrow and deep.

## 3. Choose the amount of growth

Open **2 Wings & growth**. A wing is a substantial connected section, not a small facade notch.

For a first residential style, try counts 0, 1 and 2 with weights 40, 45 and 15. The table shows the resulting shares. Weights do not need to sum to 100: weights 1 and 3 mean shares of 25% and 75%.

Keep **Per addition chance** at 100% initially and use the zero-count row to preserve simple buildings. This avoids having two probability controls reduce growth at once. A Rectangle starting shape always has no wings, and T/U starting structures need at least two when growth is enabled. If you want the count table to be the main control, give most shape weight to **Free successive growth** and **L — corner wing**.

For buildings expanded over time, increase the count to 3–5, then increase **Attach to earlier addition chance**. Set local details low while doing this; real wings should carry the complexity. An addition share of 20% on a 200 m² target means roughly 40 m² of net new area, with overlap counted once.

If layouts repeatedly fail, avoid increasing every constraint at once. Reduce the number of wings, widen the allowed body/addition shares, or allow smaller minimum wing dimensions. Preview rejection reasons identify the conflicting constraints.

## 4. Add angles and a little detail

In **3 Angles & detail**:

- **Section angles** turn wings relative to their parent. Orthogonal stays aligned; Weighted uses editable angle rows; Continuous permits intermediate angles; Context uses actual frontage alignment.
- **Building orientation** rotates the entire detached building relative to the road or lot. It is separate from wing deflection. Attached rows preserve their shared frontage.
- Start with modest turn chance and a high weight for 0°. Increasing turn chance does not guarantee that every accepted wing is angled, since 0° can still be selected and fitting may reject candidates.
- Expand **Local details** only after the main silhouette is convincing. Prefer fewer substantial features to a large number of tiny cuts. New presets start with a minimum detail depth of 0.8 m.
- Keep enclosed courtyards off for ordinary residential buildings. An open U-shaped yard is a different shape and does not create a multipolygon hole.

Under **Advanced → Geometry quality**, **Remove join remnants smaller than** controls bounded cleanup of accidental joins. It is applied before deliberate facade detail. The cleanup budget limits how much area can change, and the final footprint is still solved and validated. Zero disables cleanup. **Numerical tolerance** is a floating-point setting, not a cut-size control; keep its 0.001 m default.

## 5. Compare and reroll

Click **Preview** beside the settings. Keep the same seed while comparing edits. Once the result is close, use **Reroll** several times to inspect variation. Hover a tile for fitting/rejection information. Individual tiles use a common drawing scale, and area labels follow the display units.

Switch to **Street segment** to inspect frontage, gaps, rows and size variation. This preview uses a flat road and no existing obstacles; it is not a simulation of the selected real lots. Real placement can reject additional candidates. Previewing does not add anything to JOSM.

Use **4 Placement & rows** to tune the street, then **5 Extras & tags** for driveways, sheds, fences and custom tags. A name or tag never implicitly changes category. Keep extras off while evaluating footprints.

The search box finds controls by label, explanation or key. Collapsible sections keep specialist controls accessible without requiring them for the first pass. **Reset section** only restores that section. **Hide preview** gives the settings more space on smaller screens.

## Compatibility and installation

Legacy styles retain the original generation behavior and form controls. To use target sizing and section growth on one, duplicate it and choose **Size & character → Style identity → Geometry engine → Compound**. The compound body-form dialog focuses on proportions and frequency; legacy forms also show their original notch settings.

Build with `bash build.sh`, or use `bash build.sh --install` to copy the JAR to the configured JOSM plugin directory. Restart JOSM after replacing an installed plugin. The artifact is `dist/virestrom-2.jar`.
