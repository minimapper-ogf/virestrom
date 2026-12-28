# Virestrom
Virestrom is a simple, automated tagging and geometry-generation tool suite designed for OpenGeofiction (OGF): Mishota.

More documentation can be found [here](https://minimapper.net/docs/virestrom.html).

## Features
All tools can be accessed from JOSM's **Tools** menu or via their keyboard shortcuts.

---

### 1. Building Creator
* **Shortcut:** `CTRL+SHIFT+Q`

Generate buildings along selected roads or inside selected lots. Select Residential, Commercial, or Industrial, then choose a saved style. The new Compound engine supports successive wings, broad section angles, independent local detail, preferred or strict finished-area ranges, and optional courtyard multipolygons. Original styles remain on the Legacy engine.

Select streets to use **Along selected roads**. To limit street placement to a closed outline, select the outline and choose **Along streets within selected areas**. With only the outline selected, the tool uses nearby mapped streets, including ways tagged `highway=track`. Choose **One building per lot** to place one building in each selected parcel.

See [the style-building guide](STYLE_BUILDING_GUIDE.md) for the preset → size → wings → preview workflow.

---

### 2. Building Tagger
* **Shortcut:** `CTRL+SHIFT+X`

Configure a **building type mix** with relative weights from 0–10. For example, house weight 2 and apartments weight 8 produces a 20% / 80% chance per building. Each type has its own profile, with weighted levels and residents, small live charts, apartment unit area, floor height and optional added tags. Draw directly on the charts or drag the weight bars to set values with the mouse; right-drag erases, and double-click retains exact numeric entry. Values beyond the initial 0–10 range can be added explicitly. Eighteen building types are included, and custom types can be added.

Apartments calculate units from footprint area × levels / unit size, sample residents separately per unit, and sum the result. Optional business employee-density weights support employees per 100 m² or 1,000 ft² of total floor area. Blank **Added tags** creates no placeholder name, employee or classification tags; existing unrelated tags are preserved.

Only eligible closed ways and multipolygon relations are tagged. Nodes, roads, open ways and mapped non-building areas are skipped. Selected multipolygon members are not tagged separately. Apply is one undoable operation; redo restores the same random results. Address numbering advances per tagged building, and settings are remembered across sessions.

See [the building tagger guide](BUILDING_TAGGER_GUIDE.md).

---

### 3. Subdivide Land Parcels
* **Shortcut:** `CTRL+SHIFT+L`

Select closed block outlines and optionally surrounding roads, then run **Tools → Subdivide Land Parcels**. Choose Imperial or Metric display units, then select a preset:

* **US example - mixed survey fields:** larger survey-aligned fields mixed with small acreages.
* **Switzerland example - meadow patchwork:** smaller meadow parcels, grouped into local field directions with slanted and gently curved shared boundaries.

The new **Local field patchwork** layout divides a block into groups before subdividing each group along its own direction. All previous layouts and presets remain available. Size means, spreads, minimum widths, merges, road setbacks and boundary wobble remain adjustable. Example-inspired presets are procedural approximations; roads and the selected outline determine the available geometry. They do not infer terrain from elevation data.

Select surrounding roads for frontage and orientation, or a way tagged `survey=baseline` to define a survey direction. Set **Road setback buffer** to zero for full coverage of the original outline. Generated lots replace the selected outlines in one undoable operation.

### Fill Landuse Within Roads
* **Shortcut:** `CTRL+ALT+I`

Select roads enclosing one or more blocks, then open **Tools → Fill Landuse Within Roads**. The preview discovers bounded road faces and protects nearby buildings, mapped surface uses, and complete multipolygons automatically. Open road boundaries remain open. Roads continuing past a block, fragmented networks, surface junctions and dangling branches are supported. Bridges, tunnels and nonzero layers do not establish surface block corners.

Choose Meadow (default) or Farmland, road inset (initially 6 m), corner rounding, and exclusion clearance (initially 0.5 m). Metric and imperial display are available. Radius and minimum patch area are in **More settings**. Settings persist. Click preview pieces or use the table to omit or restore them; **Toggle selected block** changes a whole block. Pieces below the minimum area stay visible and can be restored. **Apply** creates closed ways or multipolygons with holes in one undo step, preserving every source feature.

For parcel subdivision, use the separate **Subdivide Land Parcels** action.

See [the fill guide](RURAL_LANDSCAPE_GUIDE.md).

### Fill Landuse Within Area

Draw and select an **untagged closed outline**, then open **Tools → Fill Landuse Within Area**. This is useful along mountains, water, or other edges where roads do not form a closed block. Roads, drives, waterways, buildings and mapped surface uses in and around the outline are discovered automatically. You do not need to select the roads.

The outline limits the fill. Discovered roads reserve space and can divide it into separate pieces. Road inset controls spacing along roads; it does not add a margin along your outline. Corner rounding can trim fill corners inside the outline and can be turned off to follow it exactly. Review and Apply work as in road mode, including holes, piece/area toggles, and one-step undo. Original outlines and mapped features are preserved. Overlapping selected outlines are combined, and multipolygon outlines can contain holes. If you select only tagged areas, choose their boundary role explicitly; existing mapped landuse remains protected even if selected as the boundary.

Choose **Avone-premerge** under **Layout** to divide the usable land into groups of strips, stepped plots and larger fields. Set a typical plot size and choose Farmland, Meadow or Orchard. Adjacent fields share boundaries, and small usable pockets are included. Choose **Continuous Fill** for a single fill per connected piece.

Choose **Avone** to assign your own tag groups to individual fields and merge those that share an edge and the same tags. Enter the tags for each group as `key=value; key=value` and use its slider to set the relative area weight. **Starting plot size** sets the scale of the cuts. **Typical group size** controls how far a tag tends to spread among neighboring fields. The preview reports the resulting percentages.

Choose **[Passamaqueets](RURAL_LANDSCAPE_GUIDE.md#passamaqueets)** for New England–inspired farmland and woods. It groups more regular plots by your tag weights, merges neighbors with matching tags and curves their shared borders. Use **Fields & houses** to tune straightness, angle variation, tree rows and house clearings. It remembers its own plot size, group size and tag rows separately from Avone.

Choose **Mishota** to generate road-front residential areas around mapped houses, varied wooded and grassy banks, scattered woodlots, and narrow field margins. Cropland fills the remaining connected ground. Use **Land cover** to tune farm and residential lot sizes, separate fields, adjust woodlot size and placement, or give rivers, streams and drains distinct wooded bank widths. [Sketch guides](RURAL_LANDSCAPE_GUIDE.md#guide-a-few-forests-or-fields) let you suggest where woods and fields should go while the generator shapes their boundaries. The map preview and **Reshuffle** are available for all four generated layouts.

---

### Generate Area Details

Open **Tools → Generate Area Details** and choose what to create.

- **Parking lot** fits individual spaces and connected aisles inside the drawn outline, then trims the lot boundary to the fitted layout. **Pick entrance** connects the layout to a nearby mapped road when there is a clear route.
- **Street-side parking** finds room for parallel or perpendicular bays inside your outline and leaves gaps at driveways, junctions, and crossings. It creates separate parking areas along the street.
- **Tree line** spaces trees along a line you draw. **Tree brush** lets you paint multiple strokes with an adjustable radius and density. The preview leaves gaps around mapped obstacles and existing trees.

Click **Apply** to commit the reviewed geometry in one undo step. Choose **Area suggestions** for the neighbourhood-wide workflow below.

Open **Tools → Generate Area Details** with a closed way or complete multipolygon selected, or use **Draw area** in the modeless review window. Click to place vertices, press Enter to finish, press Backspace to remove a vertex, or press Escape to cancel the sketch. The review list and map overlay share the same selection. Use **Edit** to adjust an outline, frontage, road interval, or entrance. Opposing rear gardens within 10 m can share a rear guide where the runs overlap. Clear, established rows can get a shared hedge automatically. Use **Show yard guides** to inspect garden limits and **Add hedge along guide** to propose a planting explicitly. **Show alternatives** lists other feasible placements. Right-click a road to request a tree row on the clicked side. Choose a use before keeping a public site.

**Modest Town** keeps a small set of clear tree rows and hedges based on the built frontage in the selection. It prioritizes mapped planting and public edges, spaces planting groups across the area, and can infer details from continuous residential verges and established garden rows. **Custom** lets you set fixed caps. Optional public sites still require a choice of use, with separate settings for site rarity and finish. A split uses the picked road vertices and the existing way direction for left and right. A split with ambiguous relation membership needs review in JOSM.

### Population Statistics

Open the dockable **Population Statistics** panel from the **Windows** menu. Select a boundary relation, multipolygon, or closed way on the map, then click **Run count**. The panel reports the selected area name, sum of `building:residents`, land area, and population density. Building footprints are counted by their interior point. Relation holes are excluded, and land area deducts mapped water and sea identified by a continuous coastline. Area and density follow JOSM’s active measurement system.

### Automatic Addressing

Open **Tools → Automatic Addressing** with a selected named street or area. You can also draw an area in the review window. Choose odd/even, out-and-back, or distance-based odd/even numbering. Confirm the starts and street origins, or let compatible existing anchors establish the direction. **Reverse**, **Pick start**, and **Swap sides** update the preview. Use **Edit** to choose a corner building’s street or enter an individual number.

The planner reads loaded road ways and existing addresses beyond a cropped area. Unresolved frontages, duplicates, and incompatible intervals appear in the review list. Each tool applies its kept proposals in one JOSM undo entry.

### 4. Admin Level Tagger
* **Shortcut:** `CTRL+SHIFT+Q` or `ALT+SHIFT+Q`

Designed to streamline the creation of administrative boundary relations (e.g., states, counties, townships).
* Allows rapid entry of boundary names, populations, administrative levels, and parent regions.
* Automatically constructs JOSM boundary relations, pre-assigning member roles like `outer`.
* Saves session preferences for `admin_level` and `county` so you do not have to re-enter them constantly. Saves `is_in:state` persistently across JOSM sessions.
* *Note: Intended to accelerate basic boundary layouts. Complex multi-nested relation setups (like intricate inner-way holes) should still be verified or constructed manually.*

---

## Installation
1. Ensure you have JOSM's official **`jts`** plugin installed via JOSM's Plugin Manager.
2. Build the plugin as described below and copy `dist/virestrom-2.jar` into your JOSM plugins directory.

Information on locating your system's plugins folder can be found on the [JOSM Plugins Wiki](https://wiki.openstreetmap.org/wiki/JOSM/Plugins#Manually_install_JOSM_plugins).

---

## Development & Compiling

The project compiles with Java 11. It compiles against `josm-tested.jar` and compiles against `jts-core` (which JOSM resolves at runtime via the `Plugin-Requires: jts` manifest header).

### Compile and Package

```sh
bash test.sh
bash build.sh
```

Set `JAVA_HOME` if the JDK is not on PATH. The build creates `dist/virestrom-2.jar` locally. Install explicitly with `bash build.sh --install`, or copy the JAR to your JOSM plugins directory. Restart JOSM after installing. Running the tests generates local previews and reports in `validation/`. The road-fill tests use map fixtures in `tests/fixtures/` containing data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright).
