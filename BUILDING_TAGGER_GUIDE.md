# Building tagger

Select closed building outlines or building multipolygon relations and use **Tools → Create Building Tags** (**Ctrl+Shift+X**). Untagged closed outlines are supported. Nodes, roads, open ways, deleted/incomplete geometry, route relations and mapped non-building surface areas are skipped. When a building multipolygon is selected, tags go on its relation; its member ways and nodes are preserved.

## Type mix and profiles

On **Building type chances**, give each enabled type a weight from 0 to 10. Weights are relative and do not need to add to 10 or 100. House 2 and apartments 8 means a 20% / 80% chance, chosen independently for each building. Zero means never. The Chance column shows normalized probabilities. Draw directly on the small chart to set several type weights in one stroke, or drag horizontally on a row’s weight bar. The chart has a fixed 0–10 weight scale so bars stay under the pointer while drawing. Use only selected type sets that row to 10 and all others to zero.

The included types are house, apartments, detached, semidetached_house, terrace, bungalow, residential, commercial, retail, office, industrial, warehouse, hotel, garage, shed, school, hospital and civic. **Add building type** accepts another tag value, such as greenhouse or church. Choose its calculation mode in the type table:

- Residents per building: one resident draw for the whole building.
- Residents per apartment: calculate units and draw residents independently for each unit.
- Business / employees: optional employee-density calculation.
- Basic building: type, levels and height, without resident or employee calculations.

On **Profiles**, choose the type to configure. Profiles remain independent: a mixed house/apartment operation uses the house's own levels/residents and the apartment's own levels/residents/unit size. Settings persist across sessions. The initial configuration enables houses only; new custom types start with zero weight until enabled.

## Weighted values and small charts

Levels and residents start with values from 0 to 10. Click and drag across the chart to sketch their weights: top is weight 10, bottom is zero. Fast strokes fill every bar crossed, so you can draw a whole curve in one motion. Right-drag clears bars. Employee-density charts and the building-type chart work the same way.

You can also click or drag horizontally on the Weight column’s bars: left is zero, right is 10. Sweep vertically across rows while holding the mouse to set several weights. Double-click a weight bar or press F2 for exact numeric entry when needed. Zero weights cannot be sampled. Add value and the Value column let you extend the range above 10; Remove value removes an unused choice. Floor and resident values must be whole numbers. The chart shows raw relative weights on a stable 0–10 scale; the Chance column shows the resulting probability for each value and the mean shows the expected value. Both update while you drag. These are explicit discrete choices; the tool does not interpolate between listed values or add an unseen random tail.

Height is levels × the profile's configured height per level in metres, formatted to one decimal place. There is no hidden floor-height variation. Zero levels is allowed and produces height 0.0; for apartments it also produces zero units and residents.

For apartments, total floor area = footprint area × sampled levels. Units = floor(total floor area / configured unit area), with at least one unit for a positive floor count. Unit area is in m² and is an effective floor-area allowance per unit, including whatever circulation allowance you want to assume. Resident count is sampled separately for every unit and summed into `building:residents`; the unit count is `building:units`. Multipolygon footprint area subtracts courtyard holes. Estimates above 100,000 units or the supported resident range abort before any edits.

## Added tags and existing data

**Address and added tags** has common tags for all chosen types. Each profile also has **Added tags**, which overrides a common tag with the same key. Enter one nonempty `key=value` per line, for example:

```
operator=Example Company
ms:ccode=12-345
```

Blank adds nothing extra. Commercial and industrial profiles do not invent `name=xxx`, `employees=xxx` or classification placeholders. Existing names, employee counts and unrelated tags are preserved unless explicitly replaced by Added tags or an enabled employee estimate. Building, levels, height, residents, units and relation type cannot be overridden in Added tags; use the profile controls for generated building values.

The tagger updates its core tags. Switching away from apartments removes stale `building:units`; switching to a business/basic profile removes stale resident/unit tags. It does not delete an existing name, employee count, classification, address value or other unrelated data merely because the chosen type changed.

## Employee density

For a business profile, enable **Estimate employees** and choose employees **per 100 m²** or **per 1,000 ft²** of total floor area. Configure listed densities and weights just like residents. Add larger density values to make a wider distribution. One density is sampled for each building and multiplied by footprint area × levels divided by the selected area unit; the final count is rounded to the nearest whole employee.

By default, estimation requires `employees` to exist already or appear in common/profile Added tags. This can replace an existing placeholder or count. To create estimates on every sampled business building, turn off that condition. With estimation off, a literal added tag such as `employees=27` works normally, and no employees tag is introduced otherwise. The metric unit is 100 m²; 1,000 ft² is 92.90304 m².

## Addresses, apply, undo

Blank address fields preserve existing values. A blank first house number skips numbering. A whole starting number advances by the configured increment only for eligible tagged buildings, in a stable primitive order. Use increment zero for a repeated or alphanumeric number such as 12A. The next number is remembered for the next run; undoing tags does not rewind saved preferences.

Apply validates settings and prepares every building's tag changes before committing one **Create Building Tags** undo operation. If preparation fails, no earlier building has been changed. Undo restores prior tags, including removed or replaced values; redo restores the exact same random choices. A locked dataset or switched source layer prevents Apply. Cancel changes neither map tags nor saved profile settings.

## Verification

`bash test.sh` includes weighted probability checks, exact zero exclusions, profile/type mixing, per-unit apartment sums, employee-area conversion, optional extras, target filtering, preparation failure, multipolygon courtyards, address sequencing, saved profiles, one-step undo and deterministic redo. Mouse-event checks also cover forward/reverse drawing, fast-stroke interpolation, all-zero recovery, right-drag erasing, release handling, draggable table bars, exact numeric entry, and persistence of mouse-drawn type weights. Compact editor/chart previews are generated at `validation/building-tagger-types.png` and `validation/building-tagger-weights.png`. These are headless Swing renders; live JOSM interaction review remains pending.
