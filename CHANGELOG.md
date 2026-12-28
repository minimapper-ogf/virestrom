# Virestrom changelog

## v5.1.0

### Added

- **Passamaqueets** brings a New England–inspired layout to **Fill Landuse Within Area**. It groups regular plots using editable tag weights, merges neighboring plots with matching tags, and rounds their shared edges. Plot sizes, group sizes and tag weights are saved separately from Avone.
- **Fields & houses** lets you adjust edge straightness, angle variation and the frequency of narrow `natural=wood` strips within farmland. Set minimum and maximum clearing sizes around houses. Where a clearing falls short of a road or driveway, the generator can cut a winding gap through generated woods.
- **Mishota** adds separate farm and residential lot sizes, optional field separation, woodlot size and roadside placement controls. Set wooded bank widths independently for rivers and canals, streams, and drains and ditches. Adjust width variation and the chance of wider wooded patches.
- **Sketch guides** in Mishota let you favor woods or fields near rough outlines. Wood guides encourage one or two large stands. Field guides influence nearby parcel divisions and discourage scattered woodlots. Reshuffling keeps those preferences while varying the layout.

### Changed

- The Benin layouts are now **Avone-premerge** and **Avone**. The Indiana layout is now **Mishota**. Existing saved layout selections still work.
- **Starting plot size** describes the size of plots before merging. **Typical group size** controls how far matching tags spread across neighboring plots.

### Fixed

- Refreshing a Passamaqueets preview with the same settings and seed now produces consistent plot boundaries.

[Landuse fill guide](RURAL_LANDSCAPE_GUIDE.md)

## v5.0.0

### Added

- **Generate Area Details** fits parking lots and street-side parking, places tree lines and tree-brush strokes, and suggests neighbourhood details such as hedges and tree rows. Review and edit proposals on the map before applying them in one undo step.
- **Automatic Addressing** previews house numbers for a named street or selected area. It supports odd/even, out-and-back, and distance-based numbering. Existing addresses can establish the numbering direction, and the review lists duplicates and unresolved frontages.
- **Population Statistics** adds a dockable panel under **Windows**. Select a boundary relation, multipolygon, or closed way to see the total from `building:residents`, land area, and population density. Land area excludes mapped water and sea identified from continuous coastlines.
- **Subdivide Land Parcels** adds survey grids, ribbon lots, irregular parcels, and local field patchwork. It includes US mixed-survey and Swiss meadow presets, adjustable lot sizes and road setbacks, and metric or imperial display units.

### Changed

- **Generate Buildings** can now find streets inside selected areas and limit roadside generation to those outlines. The placement menu also offers generation along selected roads and one building per lot. Save residential, commercial, and industrial styles and preview individual footprints or a street segment. The Compound engine supports multiple wings, target footprint areas, and courtyard multipolygons. The Legacy engine is also available. [Style-building guide](STYLE_BUILDING_GUIDE.md)
- **Create Building Tags** replaces single-type runs with weighted mixes of building types and per-type distributions for levels and residents. Edit weights in charts or tables, configure apartment unit sizes and optional employee densities, and tag buildings in one undoable operation. Redo restores the same generated tags. [Building tagger guide](BUILDING_TAGGER_GUIDE.md)
- **Fill Landuse Within Roads** replaces **Split Indiana Block** on `Ctrl+Alt+I`. The road mode finds enclosed blocks in selected roads. The separate **Fill Landuse Within Area** action uses a selected outline. Both preview meadow or farmland, protect mapped features, and preserve the source geometry when applied. [Landuse fill guide](RURAL_LANDSCAPE_GUIDE.md)
- **Build and install** are separate steps. Run `bash build.sh` to produce `dist/virestrom-2.jar`, or add `--install` to copy it to the JOSM plugins directory. Run `bash test.sh` for the automated checks.

## v4.3.0

Baseline for this comparison. This build includes procedural building generation, building tagging with apartment and address calculations, **Split Indiana Block**, **Divide Way with Nodes**, and administrative boundary tagging.
