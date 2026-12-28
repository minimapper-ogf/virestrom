# Landuse fill within roads or a selected area

Select the road ways enclosing the intended blocks. Use **Tools → Fill Landuse Within Roads** or **Ctrl+Alt+I**. A rough mask is no longer required or accepted by this action. Selected areas retain their mapped exclusion roles; unsupported tagged selected areas prompt for Reference only or Protect as exclusion. There is no automatic outline fallback, endpoint repair, or guessed closure.

The initial preview selects valid bounded faces. Orange outlines show the detected blocks. Red linework shows dangling/open and non-surface selected sections. Dangles can occur inside a valid face and still reserve road space. If there is no face, inspect the highlighted network, connect genuine missing junctions in JOSM, and refresh. Automatically discovered roads reserve corridors but never add faces. Bridges, tunnels, and nonzero layers cannot establish surface block boundaries; split a selected way at grade changes when its tagging is too coarse to describe the crossing.

## Fill within a drawn area

Use **Tools → Fill Landuse Within Area** when the road network does not enclose the space you want to fill. Draw and select one or more untagged closed outlines. There is no default keyboard shortcut for this separate action; **Ctrl+Alt+I** continues to launch road mode.

All nearby supported roads, drives, waterways, buildings and mapped surface uses are discovered automatically. No road selection or closed road loop is required. The outline is the hard fill limit. Road corridors divide or indent the available land; enclosed buildings and mapped areas become holes. Overlapping selected outlines are unioned, disjoint outlines are supported, and complete multipolygon boundaries retain their holes. Open, incomplete or self-crossing outlines are rejected without guessed repair.

Road inset applies along discovered roads, not along the drawn outline. With corner rounding off and no exclusions, the output follows the outline exactly, within coordinate precision. With rounding on, convex fill corners are trimmed inside the outline after reserving road space and before subtracting mapped areas. This can also trim corners on the outline; turn it off to retain those corners. Mapped exclusion edges are never filleted.

Selected untagged outlines are used as boundaries automatically. Selected tagged surface areas remain exclusions. If there is no untagged outline selected, a boundary-role dialog lets you choose explicitly from selected closed ways and multipolygon relations. An existing mapped landuse still protects its footprint when used as a boundary. For new fill around it, draw a separate untagged outline.

Use **Toggle selected area** to keep or omit all usable pieces belonging to a boundary component. Apply preserves the original outline, its nodes and tags, every discovered feature, and relation memberships. It creates the generated areas in one undoable **Fill Landuse Within Area** command. The same stale-preview, cancellation, locked-layer and coordinate validation checks apply to both modes.

### Avone-premerge

Under **Layout**, choose **Avone-premerge** and click **Preview / refresh**. The layout uses nearby outline and corridor edges for direction, groups related plots and varies their sizes. Long boundaries, staggered ends and stepped cuts form separate plots. Choose Farmland, Meadow or Orchard. The typical plot size starts at 1 hectare (about 2.47 acres) and applies to the overall scale of the layout.

The layout keeps all usable ground up to the outline and the existing road, waterway and feature clearances. Corner rounding and the minimum patch area controls are disabled for this layout. Tight pockets can remain a single small plot. Adjacent plots share newly created boundary nodes, including where one plot ends along another plot's side. The layout is based on mapped geometry and can be reviewed over an imagery layer in JOSM.

### Avone

This layout makes the same cuts as **Avone-premerge**, tags each individual field, and then dissolves edges shared by fields with identical tags. **Starting plot size** controls the initial cuts. **Typical group size** starts at 6 hectares (about 14.83 acres) and controls how far the same tag tends to spread into neighboring fields. Adjoining patches of the same type can merge into a larger patch. The layout retains the stepped shapes and respects the same road and feature clearances.

Enter one or more tags per row, separated by semicolons, such as `landuse=orchard; trees=apple` or `natural=scree`. Use **Add tag group** for another combination and its slider to set the relative share of usable area. A weight of zero disables that group. Set at least one group to a positive weight. Each individual field gets all the tags from its assigned row, and the preview shows the actual area shares after merging.

### Passamaqueets

This New England–inspired layout starts with regular plots that follow the local direction of the land. Neighboring plots tend to receive the same tags. After merging adjoining plots with identical tags, the generator softens steps and rounds the shared corners. The selected outline, road margins, mapped exclusions and junctions stay in place.

![Passamaqueets preview with green woods and tree rows, tan fields, red houses and pale clearings](validation/passamaqueets-preview.png)

The example uses the starting weights of 65 for `natural=wood` and 35 for `landuse=farmland`. Edit or remove either row and add your own tag combinations just as in Avone. Weights target shares of usable land. Check the preview for the actual percentages after smoothing.

- **Starting plot size** defaults to 1 ha. Smaller plots allow finer bends and smaller clearings. On very large connected areas, the generator increases the plot size to keep the preview manageable.
- **Typical group size** defaults to 6 ha. Increase it for broader runs of the same cover. Adjacent groups can merge into a much larger area.
- **Reshuffle** tries another arrangement with the same settings. Passamaqueets stores both sizes and all tag rows separately from Avone.

#### Fields & houses

Use this tab to tune Passamaqueets independently of the area weights.

| Control | Default | Effect |
| --- | --- | --- |
| Edge straightness | 30% | Increase for straighter sides and sharper corners. At 100% the cuts are straight and the generator skips smoothing. |
| Angle variation | ±16° | Controls how far each cut can rotate from the local alignment. Try 0° with 100% straightness for a regular layout. |
| Field tree row frequency | 15% | Chance of a narrow `natural=wood` polygon along a former plot division within merged `landuse=farmland`. Set to zero to disable. |
| Minimum opening size | 1,500 m² | Lower target for an opening around a home, including its footprint. |
| Maximum opening size | 5,500 m² | Upper target before clipping or merging neighboring openings. Set both sizes to zero to disable house clearings. |

The generator subtracts each tree row from farmland. Rows are separate, reviewable areas about 3.6–7 m wide. Even a farmland-only tag mix can include woods when this control is enabled. Set the frequency to zero and refresh to keep the entire field filled with farmland.

The pale openings in the example are gaps in the generated land cover. Passamaqueets recognizes residential building tags and estimates likely homes from nearby buildings and the size of generic `building=yes` footprints. Review these guesses in the preview. The house and its exclusion clearance always stay protected. Neighboring openings can join, and roads, existing features and the outer boundary can limit their size.

If an opening already reaches a surface road or driveway margin, the generator leaves it alone. Otherwise it looks for a nearby road and cuts a winding gap through generated woods along the route. Fields stay filled, mapped features remain untouched and the generator adds no driveway way. An opening can remain isolated when there is no suitable road or a mapped barrier blocks the route.

### Mishota

Start with a selected outline and the mapped roads, building footprints, and waterways or water areas. The layout fits residential landuse to plausible road frontage around houses and nearby outbuildings. It reports houses with unclear frontage and yards inferred from generic building tags in the preview. Existing mapped landuse remains a constraint.

The layout first infers a parcel map from road frontage, the road grid, and the placement of farm homes. At the default 80-acre target, parcels are often roughly 40–120 acres. Connected parcels can belong to one inferred holding, including occasional back lots. Waterways can bend the parcel edges. Turn on **Show lot outlines** beside **Reshuffle** to see the inferred farmland parcels and residential lots as dashed purple lines. The lines appear only on the preview.

Use **Homes with farmland (%)** to choose the approximate share of detected road-front homes that anchor larger holdings. It defaults to 25%. Smaller non-farm lots use one residential shape. Where a lot is at least twice the size of the developed yard, its larger rear or side section can be meadow. At the default 3-acre target, non-farm lots generally aim for 1–5 acres, occasionally up to 10, where neighboring houses, waterways and the outline leave space. Farmland fills the rest of the usable ground, including blocks with no houses.

The layout places short, tapering grassy dividers along selected holding boundaries, at least 350 feet from road centerlines. Woodlots favor parcel junctions and sometimes occupy a substantial part of a smaller parcel. Meadow can round a recessed woodlot corner where it meets cropland. Drains and rivers get mixed open, grassy, and wooded reaches. Water lines leave the fill connected, and mapped water areas are excluded up to the shoreline.

Under **Land cover**, the Mishota tabs remember your settings when you reopen the dialog. Switch display units to use hectares and metres or acres and feet.

- **Lots & fields** controls the target farm lot area, typical residential lot area, yard scale, farm home share and divider frequency. Turn on **Keep farm fields separate** to split farmland along the inferred lot lines. By default, adjoining crops stay connected. Road frontage, access, nearby houses and available space can limit the splits. Without roads the automatic survey leaves cropland connected.
- **Woodlots** controls the typical side length of a generated woodlot (120 m by default), frequency and chance of roadside placement when no junction is chosen. Some larger woodlots can occupy much of a parcel.
- **Waterways** controls wooded coverage and typical width on each side of a centerline or shoreline. Defaults are 140 m for rivers and canals, 35 m for streams and other waterways, and 12 m for drains and ditches. A zero width suppresses woods for that type. Lower **Bank width variation** for straighter edges. Lower **Wooded shoulder chance** to reduce occasional wider patches. For a uniform strip set both to zero and wooded coverage to 100%.

#### Guide a few forests or fields

1. Open the tool with just the outer fill outline selected. Draw standalone untagged closed ways inside it, or use ones you drew earlier. Keep guides from overlapping each other.
2. Choose **Sketch guides**. Select one or more sketches on the map and click **Favor woods here** or **Favor fields here**. Repeat for the other type as needed.
3. Refresh the preview. **Favor woods here** aims for one or two large stands covering roughly 60–75% of the usable sketch area. Edges can extend past your sketch. The typical woodlot size controls scattered woods elsewhere. Setting woodlot frequency to zero still allows these suggested woods. **Favor fields here** nudges nearby survey cuts toward the edges of the sketch and discourages random woodlots there. Turn on **Show lot outlines** to see the effect where there is road frontage. Roads, protected features, buildings, yards and banks still take priority. Use **Reshuffle** to try another arrangement. **Clear guides** removes the preferences for this dialog.
4. Check the result against your mapping sources. Apply leaves the original ways in place. Remove temporary sketches before uploading.

In Avone-premerge, Avone, Passamaqueets or Mishota, click **Reshuffle** to preview a different arrangement at the current settings. **Preview / refresh** keeps the same variation while the fill dialog stays open.

## Settings and review

- Output: Meadow or Farmland; initially Meadow.
- Road inset: selected-road centerline to output edge, initially 6 m.
- Small corner rounding: initially on. Only turns strictly greater than 30° qualify. Short dense convex bends are coalesced into end tangents before filleting. Fillets clamp to neighboring segments, trim inward and remain inside the safe inset. Concave corners retain the safe shape. Arc approximation error is at most 2 cm.
- Exclusion clearance: initially 0.5 m, including unyarded building footprints; zero is supported.
- More settings: rounding radius (initially 5 m) and minimum patch area (initially 100 m²).
- Display units: metric or imperial; calculation remains in metres. Distances and area convert together; choices are remembered.

Click a preview piece to keep or omit it. Ctrl-click selects its row. Select a table row and use **Toggle selected block** to keep or omit every usable piece in that block. Small pieces are initially omitted but remain visible and can be restored. Insets and exclusions may split or eliminate narrow areas; the preview reports disconnected pieces and fully protected/filled blocks. There is no vertex-count target.

Apply adds only kept output in one undoable operation. A simple area becomes a closed tagged way; an area with cutouts becomes a tagged multipolygon with separate untagged outer and inner ways. Each disconnected component is independent. Cancel makes no edits. Data/settings changes, source layer switches, and dataset locking invalidate the preview. A stale preview stays visible until refreshed, with Apply disabled. Repeat runs protect prior generated landuse.

## Protection and numerical behavior

Supported surface uses are centralized in `RuralInputReader.role`: buildings; landuses including forest, farmyard, residential and existing agricultural areas; mapped water; supported natural surfaces; parks, gardens, sports surfaces and selected amenity/aeroway surfaces. Broad place labels, administrative boundaries and route relations alone are not exclusions. Complete relation member geometry and holes are retained. Invalid/incomplete supported areas conservatively block their affected extent and produce notices. A clearing in a forest is available unless another feature occupies it.

Exclusion areas are buffered with mitred corners, unioned and subtracted after road rounding. Existing feature edges are not filleted. Interior roads and drives reserve half their mapped `width`, at least the configured road inset. Without a usable metric width, road full-width fallback is 8 m, drive/track/path fallback is 4 m, and stream/waterway fallback is 3 m plus exclusion clearance on each side. Bridges, tunnels and nonzero layers do not reserve a surface corridor. Buildings outside mapped yards produce a notice so the mapper can decide whether to map yards first.

Coordinates are rounded once to seven decimal places for output and validated again before commands are committed. There is no hidden conversion-time inset or mandatory field separation. A 2 cm numerical tolerance accounts for coordinate conversion; this is not an additional clearance. Collapsed or invalid converted pieces are visibly blocked. All commands are prepared before dataset mutation. Source ways, nodes and relation memberships are preserved, including on undo/redo.

The snapshot uses a spatial query around the selected roads or closed outlines with a bounded 180 m neighborhood and copies required relation members and nodes. Containing areas are included even when their vertices lie outside the extent. Geometry work runs off the UI thread; stale/cancelled results cannot publish.

## Verification

Run `bash test.sh` and `bash build.sh` with a JDK on PATH (or set JAVA_HOME). The Java target remains 11. The focused rural checks exercise planar faces, open boundaries, bridges, duplicate/reversed edges, nested rings, strict rounding thresholds and dense bends, safe concave corners, exclusions and holes, building notices, zero clearance, local discovery, incomplete relations, deterministic output, cancellation, stale publication, repeat runs and multipolygon undo/redo. Existing building and survey checks remain in the full suite.

`validation/road-block-swiss.svg` and `validation/road-block-us.svg` are generated from the exact unchanged supplied map contexts used by the focused checks, selecting their complete road ways. Gray shows source surface areas, blue reserved corridors, brown source buildings, green kept fill, pale gray omitted pieces, and orange detected road blocks. No agricultural tags are removed for these trials. Calculation summaries are in `validation/road-block-context-results.txt`.

Area-mode checks additionally cover automatic discovery across open roads, no outline setback, mapped cutouts, detached snapshots, outline union and multipolygon holes, invalid outlines, repeat runs, source preservation, and complete undo/redo. `validation/area-fill-preview.svg` shows the exact synthetic outline, road, stream, forest and building used by those checks.
