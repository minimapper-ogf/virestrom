# Landuse fill within roads or a selected area

Select the road ways enclosing the intended blocks. Use **Tools → Fill Landuse Within Roads** or **Ctrl+Alt+I**. A rough mask is no longer required or accepted by this action. Selected areas retain their mapped exclusion roles; unsupported tagged selected areas prompt for Reference only or Protect as exclusion. There is no automatic outline fallback, endpoint repair, or guessed closure.

The initial preview selects valid bounded faces. Orange outlines show the detected blocks. Red linework shows dangling/open and non-surface selected sections. Dangles can occur inside a valid face and still reserve road space. If there is no face, inspect the highlighted network, connect genuine missing junctions in JOSM, and refresh. Automatically discovered roads reserve corridors but never add faces. Bridges, tunnels, and nonzero layers cannot establish surface block boundaries; split a selected way at grade changes when its tagging is too coarse to describe the crossing.

## Fill within a drawn area

Use **Tools → Fill Landuse Within Area** when the road network does not enclose the space you want to fill. Draw and select one or more untagged closed outlines. There is no default keyboard shortcut for this separate action; **Ctrl+Alt+I** continues to launch road mode.

All nearby supported roads, drives, waterways, buildings and mapped surface uses are discovered automatically. No road selection or closed road loop is required. The outline is the hard fill limit. Road corridors divide or indent the available land; enclosed buildings and mapped areas become holes. Overlapping selected outlines are unioned, disjoint outlines are supported, and complete multipolygon boundaries retain their holes. Open, incomplete or self-crossing outlines are rejected without guessed repair.

Road inset applies along discovered roads, not along the drawn outline. With corner rounding off and no exclusions, the output follows the outline exactly, within coordinate precision. With rounding on, convex fill corners are trimmed inside the outline after reserving road space and before subtracting mapped areas. This can also trim corners on the outline; turn it off to retain those corners. Mapped exclusion edges are never filleted.

Selected untagged outlines are used as boundaries automatically. Selected tagged surface areas remain exclusions. If there is no untagged outline selected, a boundary-role dialog lets you choose explicitly from selected closed ways and multipolygon relations. An existing mapped landuse still protects its footprint when used as a boundary. For new fill around it, draw a separate untagged outline.

Use **Toggle selected area** to keep or omit all usable pieces belonging to a boundary component. Apply preserves the original outline, its nodes and tags, every discovered feature, and relation memberships. It creates the generated areas in one undoable **Fill Landuse Within Area** command. The same stale-preview, cancellation, locked-layer and coordinate validation checks apply to both modes.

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
