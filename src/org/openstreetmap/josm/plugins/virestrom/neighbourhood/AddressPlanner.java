package org.openstreetmap.josm.plugins.virestrom.neighbourhood;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.openstreetmap.josm.data.coor.LatLon;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.NeighbourhoodInput.Feature;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.ReviewPlan.*;
import org.openstreetmap.josm.plugins.virestrom.neighbourhood.StreetNetwork.*;
import static org.openstreetmap.josm.plugins.virestrom.neighbourhood.StreetNetwork.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.GF;

final class AddressPlanner {
    enum Scheme {
        PARITY("Odd / even"), LOOP("Consecutive out and back"), DISTANCE("Distance-based odd / even");
        private final String label;
        Scheme(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    static final class Direction {
        final boolean reverse;
        final LatLon origin;
        Direction(boolean reverse, LatLon origin) { this.reverse = reverse; this.origin = origin; }
    }

    static final class Settings {
        final Scheme scheme;
        final boolean swap, confirm, partial;
        final int left, right;
        final double interval;
        final Map<String,Direction> directions;
        final Set<String> separate;

        Settings(Scheme scheme, boolean swap, boolean confirm, boolean partial, int left, int right, double interval,
                Map<String,Direction> directions, Set<String> separate) {
            this.scheme = scheme;
            this.swap = swap;
            this.confirm = confirm;
            this.partial = partial;
            this.left = left;
            this.right = right;
            this.interval = interval;
            this.directions = Map.copyOf(directions);
            this.separate = Set.copyOf(separate);
        }
    }

    private static final Pattern NUMBER = Pattern.compile("^(\\d{1,8})(?:\\s*[\\p{L}]+)?$");
    private static final Pattern RANGE = Pattern.compile("^(\\d{1,8})\\s*[-–]\\s*(\\d{1,8})$");

    private static final class Reservation {
        final Feature source;
        final String street, locality, raw;
        final int low, high;
        Reservation(Feature source, String street, String locality, String raw) {
            this.source = source;
            this.street = street;
            this.locality = locality;
            this.raw = raw.strip();
            Matcher range = RANGE.matcher(this.raw);
            Matcher number = NUMBER.matcher(this.raw);
            if (range.matches()) {
                int a = Integer.parseInt(range.group(1)), b = Integer.parseInt(range.group(2));
                low = Math.min(a,b);
                high = Math.max(a,b);
            } else if (number.matches()) {
                low = Integer.parseInt(number.group(1));
                high = low;
            } else {
                low = -1;
                high = -1;
            }
        }
        boolean plain() { return low > 0 && raw.equals(Integer.toString(low)); }
        boolean reserves(int n) { return low <= n && n <= high; }
    }

    private static final class Frontage {
        final Feature feature;
        final Coordinate point;
        final boolean target, inScope;
        final String locality, forced;
        final Map<String,String> choices;
        final Reservation anchor;
        double along;
        boolean left;
        String number, issue;

        Frontage(Feature feature, Coordinate point, boolean target, boolean inScope, String locality, String forced,
                Map<String,String> choices, Reservation anchor) {
            this.feature = feature;
            this.point = point;
            this.target = target;
            this.inScope = inScope;
            this.locality = locality;
            this.forced = forced;
            this.choices = choices;
            this.anchor = anchor;
        }
    }

    ReviewPlan plan(NeighbourhoodInput input, Settings settings, Map<String,Edit> edits, Set<String> skipped) {
        StreetNetwork network = new StreetNetwork(input, true, settings.separate);
        Map<String,List<Frontage>> frontages = new HashMap<>();
        Map<String,List<Reservation>> reservations = new HashMap<>();
        List<Group> groups = new ArrayList<>();
        List<Street> visible = new ArrayList<>();
        Set<String> active = new HashSet<>();
        for (Street street : network.streets) {
            boolean inScope = input.mask == null ? street.selected : street.intersects(input.mask);
            if (inScope) {
                visible.add(street);
                active.add(street.key);
            }
        }
        Map<Feature,Street> mappedStreet = new HashMap<>();
        for (Feature f : input.features) {
            NeighbourhoodInput.checkCancelled();
            if (!f.has("addr:housenumber")) continue;
            String name = normalize(f.get("addr:street"));
            Geometry frontage = f.building() ? StreetNetwork.frontage(input,f) : f.geometry;
            List<Street> nearby = candidates(network, frontage, name, locality(f));
            Street street = nearby.size() == 1 ? nearby.get(0) : null;
            if (street != null) mappedStreet.put(f, street);
            if (name.isEmpty() && street != null) name = street.normalized;
            if (name.isEmpty()) {
                if (input.mask != null && input.inside(f.geometry.getInteriorPoint()))
                    groups.add(addressGroup(f,null,f.get("addr:housenumber"),Map.of(),
                            "Existing address has no confidently identified street.",true));
                continue;
            }
            String city = locality(f);
            if (city.isEmpty() && street != null) city = street.locality;
            Reservation reservation = new Reservation(f, name, city, f.get("addr:housenumber"));
            reservations.computeIfAbsent(name, k -> new ArrayList<>()).add(reservation);
            if (street != null && active.contains(street.key) && street.line != null) {
                Coordinate location = frontage.getInteriorPoint().getCoordinate();
                frontages.computeIfAbsent(street.key, k -> new ArrayList<>()).add(
                        new Frontage(f, location, false, input.inside(f.geometry.getInteriorPoint()), city, null, Map.of(), reservation));
            }
        }
        for (Feature f : input.features) {
            NeighbourhoodInput.checkCancelled();
            if (!f.building() || f.auxiliary() || f.has("addr:housenumber")) continue;

            boolean inMask = input.inside(f.geometry.getInteriorPoint());
            boolean existing = false;
            for (Feature near : input.near(f.geometry, .15)) {
                if (near == f || !(near.geometry instanceof Point) || near.geometry.distance(f.geometry) > .15) continue;
                if (near.has("addr:housenumber")) existing = true;
            }
            if (existing) continue;
            Geometry frontage = StreetNetwork.frontage(input,f);
            String explicitName = normalize(f.get("addr:street"));
            List<Street> nearby = candidates(network, frontage, explicitName, locality(f));
            if (nearby.isEmpty()) {
                if (input.mask != null && inMask)
                    groups.add(addressGroup(f, null, null, Map.of(), "No plausible named street frontage.", false));
                continue;
            }
            Map<String,String> choices = new LinkedHashMap<>();
            for (Street s : nearby) if (active.contains(s.key)) choices.put(s.key, streetLabel(s));
            if (choices.isEmpty()) continue;
            Edit edit = edits.get("address/" + f.key);
            Street access = StreetNetwork.viaAccess(input,frontage,nearby);
            Street chosen = access != null ? access : nearby.get(0);
            if (edit != null && edit.street != null)
                chosen = nearby.stream().filter(s -> s.key.equals(edit.street)).findFirst().orElse(null);
            else if (access == null && nearby.size() > 1 && distance(nearby.get(1), frontage) - distance(chosen, frontage)
                    < (frontage instanceof Point ? 4 : 12)) chosen = null;
            if (chosen == null) {
                if (inMask) groups.add(addressGroup(f, null, null, choices, edit != null && edit.street != null
                        ? "The edited street no longer has a plausible frontage."
                        : "Corner or near-tie frontage. Choose a street.", false));
                continue;
            }
            if (!active.contains(chosen.key)) continue;
            if (skipped.contains("address/" + f.key)) {
                if (inMask) groups.add(addressGroup(f,chosen,null,choices,"Skipped building",false));
                continue;
            }
            if (chosen.line == null) {
                if (inMask) groups.add(addressGroup(f, chosen, null, choices, chosen.issue, false));
                continue;
            }
            Coordinate point = frontage.getInteriorPoint().getCoordinate();
            String city = locality(f);
            if (city.isEmpty()) city = chosen.locality;
            frontages.computeIfAbsent(chosen.key, k -> new ArrayList<>()).add(new Frontage(f, point, inMask, inMask,
                    city, edit == null ? null : edit.number, choices, null));
        }
        List<Street> directions = new ArrayList<>();
        for (Street street : visible) {
            NeighbourhoodInput.checkCancelled();
            List<Frontage> entries = frontages.getOrDefault(street.key, List.of());
            if (street.line == null) {
                groups.add(streetGroup(street, null, street.issue, true));
                directions.add(street);
                continue;
            }
            Direction override = settings.directions.get(street.key);
            List<Reservation> reserved = reservations.getOrDefault(street.normalized, List.of());
            boolean reverse = override != null && override.reverse;
            if (override == null && !settings.confirm) {
                int forwardFit = fit(street.line, entries, settings);
                int reverseFit = fit((LineString) street.line.reverse(), entries, settings);
                if (forwardFit >= 2 && forwardFit > reverseFit) reverse = false;
                else if (reverseFit >= 2 && reverseFit > forwardFit) reverse = true;
                else {
                    directions.add(street);
                    groups.add(streetGroup(street, street.line, "Confirm the origin and starting values or pick a start on the map.", true));
                    for (Frontage f : entries) if (f.target) groups.add(addressGroup(f.feature, street, null, f.choices,
                            "Street origin needs confirmation.", false));
                    continue;
                }
            }
            LineString line = reverse ? (LineString) street.line.reverse() : street.line;
            double origin = override == null || override.origin == null ? 0
                    : new LengthIndexedLine(line).project(NeighbourhoodInput.local(input.frame, override.origin));
            Street directed = new Street(street.ways, line, null, input.selectedRoads, origin);
            directions.add(directed);
            boolean partial = input.mask != null && !input.mask.covers(line) || origin > 1;
            String message = street.locality.isEmpty() ? "Locality unknown. Duplicate checks include addresses with unknown locality."
                    : "Locality " + street.locality + ".";
            if (origin > 1) message += " Numbering starts at the picked point.";
            groups.add(streetGroup(street, line, message, false));
            for (Frontage f : entries) {
                Projection p = new Projection(line, f.point);
                f.along = p.distance - origin;
                f.left = p.left;
                if (f.target && f.along < -.1) f.issue = "The building is before the chosen origin.";
                if (f.target && p.setback < 1) f.issue = "The frontage is too close to the centreline to establish a side.";
                if (f.target && settings.scheme == Scheme.LOOP && partial && !settings.partial)
                    f.issue = "Out-and-back needs the full street or confirmed starting values for both sides of a partial run.";
            }
            boolean explicitPartial = partial && settings.partial && settings.scheme == Scheme.LOOP;
            List<Frontage> numbered = entries;
            if (explicitPartial) {
                numbered = new ArrayList<>();
                for (Frontage f : entries) if (f.inScope) numbered.add(f);
            }
            number(numbered, reserved, settings, explicitPartial);
            for (Frontage f : entries) {
                if (f.anchor != null) groups.add(addressGroup(f.feature, street, f.anchor.raw, Map.of(),
                        f.issue != null ? f.issue : f.anchor.low < 0 ? "Existing address has an unclear format. Review nearby numbering."
                            : "Existing address", true));
                else if (f.target) groups.add(addressGroup(f.feature, street, f.number, f.choices, f.issue, false));
            }
            for (Reservation r : reserved) if (!mappedStreet.containsKey(r.source) && compatible(r.locality, street.locality)
                    && r.source.geometry.distance(street.line) < 80) {
                groups.add(addressGroup(r.source, street, r.raw, Map.of(), "Existing nearby address reserved for duplicate checks", true));
            }
        }
        Set<String> found = new HashSet<>();
        for (Group g : groups) found.add(g.key);
        for (Map.Entry<String,Edit> entry : edits.entrySet()) if (entry.getKey().startsWith("address/") && !found.contains(entry.getKey())) {
            groups.add(new Group(entry.getKey(),"Unresolved frontage","Previous building address edit",
                    "The edited building or its street no longer resolves in this scope. Reset the edit to clear it.",
                    Category.ADDRESS,GF.createPolygon(),List.of(),false,true,false,List.of(),null,entry.getValue().number,Map.of()));
        }
        return new ReviewPlan(input, blockCrossRunDuplicates(groups,input,visible), directions, visible);
    }

    private static List<Group> blockCrossRunDuplicates(List<Group> groups, NeighbourhoodInput input, List<Street> streets) {
        Map<String,List<Group>> byNumber = new HashMap<>();
        Set<String> conflicts = new HashSet<>();
        Map<String,String> localities = new HashMap<>();
        for (Street street : streets) localities.put(street.key,street.locality);
        for (Group g : groups) if (g.eligible()) {
            Output out = g.outputs.get(0);
            String city = locality(input.byId.get(out.target));
            if (city.isEmpty()) city = localities.getOrDefault(g.street,"");
            String key = normalize(out.tags.get("addr:street")) + "\n" + normalize(g.number);
            List<Group> earlier = byNumber.computeIfAbsent(key,k -> new ArrayList<>());
            for (Group other : earlier) {
                String otherCity = locality(input.byId.get(other.outputs.get(0).target));
                if (otherCity.isEmpty()) otherCity = localities.getOrDefault(other.street,"");
                if (compatible(city,otherCity)) {
                    conflicts.add(g.key);
                    conflicts.add(other.key);
                }
            }
            earlier.add(g);
        }
        List<Group> checked = new ArrayList<>();
        for (Group g : groups) checked.add(!conflicts.contains(g.key) ? g : new Group(g.key,g.location,g.title,
                "Another run proposes the same street, locality and number. Change a number or skip a target.",
                g.category,g.geometry,List.of(),false,true,false,g.uses,g.street,g.number,g.choices));
        return checked;
    }

    private static int fit(LineString line, List<Frontage> entries, Settings settings) {
        List<Frontage> anchors = new ArrayList<>();
        for (Frontage f : entries) if (f.anchor != null && f.anchor.plain()) {
            Projection p = new Projection(line, f.point);
            f.along = p.distance;
            f.left = p.left;
            anchors.add(f);
        }
        if (anchors.size() < 2) return -1;
        Comparator<Frontage> order = order();
        if (settings.scheme == Scheme.LOOP) {
            boolean firstSide = !settings.swap;
            anchors.sort(Comparator.comparing((Frontage f) -> f.left != firstSide)
                    .thenComparingDouble(f -> f.left == firstSide ? f.along : -f.along)
                    .thenComparingLong(f -> f.feature.id.getUniqueId()));
            int previous = 0;
            for (Frontage a : anchors) {
                if (a.anchor.low <= previous) return -1;
                previous = a.anchor.low;
            }
            return anchors.size();
        }
        int score = 0;
        for (boolean side : new boolean[]{true, false}) {
            List<Frontage> values = new ArrayList<>();
            for (Frontage f : anchors) if (f.left == side) values.add(f);
            values.sort(order);
            int last = -1;
            for (Frontage f : values) {
                int number = f.anchor.low;
                if (number <= last || !rightParity(number, side, settings)) return -1;
                if (settings.scheme == Scheme.DISTANCE && number != slot(f.along, side, settings)) return -1;
                last = number;
                score++;
            }
        }
        return score;
    }

    private static void number(List<Frontage> entries, List<Reservation> reserved, Settings settings, boolean separateSides) {
        List<Frontage> left = new ArrayList<>(), right = new ArrayList<>();
        for (Frontage f : entries) if (f.along >= -.1) (f.left ? left : right).add(f);
        left.sort(order());
        right.sort(order());
        List<Frontage> outward = settings.swap ? right : left, inward = settings.swap ? left : right;
        int step = settings.scheme == Scheme.LOOP ? 1 : 2;
        List<Reservation> forced = new ArrayList<>();
        for (Frontage f : entries) if (f.target && f.forced != null && f.issue == null) {
            Reservation value = new Reservation(f.feature, "", f.locality, f.forced);
            if (value.low <= 0 || value.high != value.low || !NUMBER.matcher(value.raw).matches())
                f.issue = "Enter a positive number with an optional letter suffix.";
            else forced.add(value);
        }
        Map<Frontage,Integer> fixed = new IdentityHashMap<>();
        for (Frontage f : entries) {
            if (f.anchor != null && f.anchor.plain()) fixed.put(f, f.anchor.low);
            if (f.anchor != null && f.anchor.low < 0) for (Frontage neighbour : entries)
                if (neighbour.target && neighbour.left == f.left && Math.abs(neighbour.along-f.along) < 18)
                    neighbour.issue = "An existing house number near this frontage has an unclear format.";
            if (!f.target || f.forced == null || f.issue != null) continue;
            Reservation value = new Reservation(f.feature, "", f.locality, f.forced);
            boolean suffix = !value.plain();
            if (reserved.stream().anyMatch(r -> compatible(r.locality, f.locality)
                        && (r.raw.equalsIgnoreCase(value.raw) || !suffix && r.reserves(value.low)))
                    || forced.stream().anyMatch(r -> r.source != f.feature && compatible(r.locality, f.locality)
                        && (r.raw.equalsIgnoreCase(value.raw) || r.low == value.low && (r.plain() || value.plain())))) {
                f.issue = "That house number duplicates a loaded or edited address.";
            } else if (!rightParity(value.low, f.left, settings)) {
                f.issue = "The edited number conflicts with this side’s parity.";
            } else {
                fixed.put(f, value.low);
                f.number = value.raw;
            }
        }
        List<Reservation> all = new ArrayList<>(reserved);
        all.addAll(forced);
        if (settings.scheme == Scheme.DISTANCE) {
            distanceNumbers(left, all, fixed, settings);
            distanceNumbers(right, all, fixed, settings);
        } else if (settings.scheme == Scheme.LOOP) {
            Collections.reverse(inward);
            if (separateSides) {
                sequential(outward, all, fixed, settings, start(!settings.swap, settings), step);
                sequential(inward, all, fixed, settings, start(settings.swap, settings), step);
            } else {
                List<Frontage> loop = new ArrayList<>(outward);
                loop.addAll(inward);
                sequential(loop, all, fixed, settings, settings.left, step);
            }
        } else {
            sequential(left, all, fixed, settings, start(true, settings), step);
            sequential(right, all, fixed, settings, start(false, settings), step);
        }
        Map<String,List<Frontage>> used = new HashMap<>();
        for (Frontage f : entries) if (f.target && f.number != null && f.issue == null) {
            List<Frontage> duplicates = used.computeIfAbsent(normalize(f.number), k -> new ArrayList<>());
            for (Frontage other : duplicates) if (compatible(other.locality, f.locality)) {
                f.issue = "Another proposal uses this street, locality and number.";
                other.issue = f.issue;
            }
            duplicates.add(f);
        }
    }

    private static Comparator<Frontage> order() {
        return Comparator.comparingDouble((Frontage f) -> f.along).thenComparingLong(f -> f.feature.id.getUniqueId())
                .thenComparing(f -> f.feature.key);
    }

    private static void sequential(List<Frontage> frontages, List<Reservation> reserved, Map<Frontage,Integer> fixed,
            Settings settings, int start, int step) {
        int from = 0, previous = start - step;
        boolean lastValid = true;
        for (int i = 0; i <= frontages.size(); i++) {
            NeighbourhoodInput.checkCancelled();
            Frontage end = i == frontages.size() ? null : frontages.get(i);
            if (end != null && !fixed.containsKey(end)) continue;
            int upper = end == null ? Integer.MAX_VALUE : fixed.get(end);
            boolean usable = end == null || rightParity(upper, end.left, settings);
            boolean ordered = upper > previous || end != null && end.forced != null && !end.number.equals(Integer.toString(upper))
                    && upper == previous;
            boolean valid = lastValid && usable && ordered;
            List<Frontage> interval = frontages.subList(from, i);
            int number = previous + step;
            for (Frontage f : interval) {
                if (f.anchor != null || f.issue != null) continue;
                if (valid) number = nextFree(number, step, reserved, f.locality);
                if (!valid || number >= upper) {
                    valid = false;
                    break;
                }
                if (f.target) f.number = Integer.toString(number);
                number += step;
            }
            if (!valid) for (Frontage f : interval) if (f.target && f.issue == null) {
                f.issue = !usable || !lastValid || !ordered ? "Existing or edited anchors conflict with the direction or parity."
                        : "Too few free numbers between anchors. Skip a target or set an explicit suffix.";
            }
            if (end != null) {
                if (!usable || !ordered)
                    end.issue = end.target ? "The edited anchor breaks street order or side parity."
                            : "Existing anchor conflicts with street order or side parity.";
                previous = usable ? upper : upper - 1;
                lastValid = usable && ordered;
            }
            from = i + 1;
        }
        for (int i = 1; i < frontages.size(); i++) {
            Frontage a = frontages.get(i-1), b = frontages.get(i);
            if (a.left == b.left && Math.abs(a.along - b.along) < .5) {
                if (a.target && a.forced == null && a.issue == null) a.issue = "Frontage position is tied. Confirm a number manually.";
                if (b.target && b.forced == null && b.issue == null) b.issue = "Frontage position is tied. Confirm a number manually.";
            }
        }
    }

    private static int nextFree(int number, int step, List<Reservation> reserved, String locality) {
        int next = number;
        while (next < 1_000_000_000) {
            int max = next - 1;
            for (Reservation r : reserved) if (compatible(locality, r.locality) && r.reserves(next)) max = Math.max(max, r.high);
            if (max < next) break;
            next += ((max - next) / step + 1) * step;
        }
        return next;
    }

    private static void distanceNumbers(List<Frontage> side, List<Reservation> reserved, Map<Frontage,Integer> fixed, Settings settings) {
        Map<Integer,List<Frontage>> slots = new HashMap<>();
        int previous = 0;
        Frontage previousEntry = null;
        for (Frontage f : side) {
            int n = fixed.getOrDefault(f, slot(f.along, f.left, settings));
            if (f.anchor != null && f.anchor.plain() && n != slot(f.along, f.left, settings)) {
                f.issue = "Existing anchor disagrees with the distance slot.";
            }
            if (f.target && f.issue == null) {
                if (f.forced == null && reserved.stream().anyMatch(r -> compatible(f.locality, r.locality) && r.reserves(n)))
                    f.issue = "The distance slot is occupied by a loaded address.";
                else if (f.forced == null) f.number = Integer.toString(n);
                slots.computeIfAbsent(n, key -> new ArrayList<>()).add(f);
            }
            if (n < previous) {
                if (f.target) f.issue = "This distance slot conflicts with a neighbouring anchor.";
                if (previousEntry != null && previousEntry.target) previousEntry.issue = "This distance slot conflicts with a neighbouring anchor.";
            }
            previous = n;
            previousEntry = f;
        }
        for (List<Frontage> collisions : slots.values()) if (collisions.size() > 1)
            for (Frontage f : collisions) if (f.forced == null) f.issue = "Several buildings occupy this distance slot.";
    }

    private static int slot(double along, boolean side, Settings settings) {
        return start(side, settings) + 2 * (int) Math.floor(Math.max(0, along) / settings.interval);
    }

    private static int start(boolean side, Settings settings) {
        return side != settings.swap ? settings.left : settings.right;
    }

    private static boolean rightParity(int number, boolean side, Settings settings) {
        return settings.scheme == Scheme.LOOP || (number & 1) == (start(side, settings) & 1);
    }

    private static boolean compatible(String first, String second) {
        return first.isEmpty() || second.isEmpty() || first.equals(second);
    }

    private static List<Street> candidates(StreetNetwork network, Geometry geometry, String name, String city) {
        List<Street> result = new ArrayList<>();
        for (Street street : network.near(geometry, 65)) {
            if ((!name.isEmpty() && !name.equals(street.normalized)) || !compatible(city, street.locality)) continue;
            if (distance(street, geometry) <= (name.isEmpty() ? 45 : 65)) result.add(street);
        }
        result.sort(Comparator.comparingDouble((Street s) -> distance(s, geometry)).thenComparing(s -> s.key));
        return result;
    }

    private static double distance(Street street, Geometry geometry) {
        return street.line == null ? street.ways.stream().mapToDouble(w -> w.geometry.distance(geometry)).min().orElseThrow()
                : street.line.distance(geometry);
    }

    private static String streetLabel(Street s) {
        return s.label() + " · " + s.ways.get(0).id.getUniqueId() + (s.locality.isEmpty() ? "" : " · " + s.locality);
    }

    private static Group streetGroup(Street street, Geometry line, String message, boolean blocked) {
        Map<String,String> runs = new LinkedHashMap<>();
        for (Feature w : street.ways) runs.put("street/" + w.key, street.label() + " · way " + w.id.getUniqueId());
        return new Group(street.key, streetLabel(street), street.label(), message, Category.ADDRESS,
                line == null ? GF.buildGeometry(street.ways.stream().map(w -> w.geometry).collect(java.util.stream.Collectors.toList())) : line,
                List.of(), false, blocked, !blocked, List.of(), street.key, null, runs);
    }

    private static Group addressGroup(Feature f, Street street, String number, Map<String,String> choices, String issue, boolean existing) {
        String label = street == null ? "Unresolved frontage" : streetLabel(street);
        String reason = issue == null ? "Reviewed building address" : issue;
        List<Output> outputs = !existing && issue == null && number != null && street != null
                ? List.of(new Output(f.geometry, Map.of("addr:street", street.name, "addr:housenumber", number), f.id, -1, -1, "Building address"))
                : List.of();
        String title = (number == null ? "Building " + f.id.getUniqueId() : number + " · " + (street == null ? "" : street.label()));
        String key = "address/" + f.key + (existing && street != null ? "/" + street.key : "");
        return new Group(key, label, title, reason, Category.ADDRESS, f.geometry, outputs, !outputs.isEmpty(),
                !existing && outputs.isEmpty(), existing, List.of(), street == null ? null : street.key, number, choices);
    }
}
