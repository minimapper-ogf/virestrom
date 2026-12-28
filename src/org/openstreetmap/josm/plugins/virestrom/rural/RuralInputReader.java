package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.*;
import java.util.function.Function;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.operation.valid.IsValidOp;
import org.locationtech.jts.operation.valid.TopologyValidationError;
import org.openstreetmap.josm.data.osm.*;
import org.openstreetmap.josm.plugins.virestrom.buildings.LocalFrame;
import org.openstreetmap.josm.plugins.virestrom.buildings.Vec2;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralInput.*;
import org.openstreetmap.josm.tools.Pair;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;

/** Copies live primitives on the EDT; conversion and discovery use only the detached copy. */
public final class RuralInputReader {
    private RuralInputReader() {}
    public static final class Snapshot {
        private final DataSet data;
        private final Map<PrimitiveId,Role> guides=new LinkedHashMap<>();
        private final Mode mode;
        private final Set<Map<String,String>> customCover;
        private final List<PrimitiveId> masks;
        private final Set<PrimitiveId> explicit, overrides;
        public Snapshot(DataSet source,Collection<? extends OsmPrimitive> masks) {
            this(source,masks,Collections.emptyList());
        }
        public Snapshot(DataSet source,Collection<? extends OsmPrimitive> masks,Collection<? extends OsmPrimitive> exclusions) {
            this(source,masks,exclusions,Mode.ROADS);
        }
        public Snapshot(DataSet source,Collection<? extends OsmPrimitive> masks,Collection<? extends OsmPrimitive> exclusions,Mode mode) {
            this(source,masks,exclusions,mode,Set.of());
        }
        public Snapshot(DataSet source,Collection<? extends OsmPrimitive> masks,Collection<? extends OsmPrimitive> exclusions,
                        Mode mode,Set<Map<String,String>> customCover) {
            this(source,masks,exclusions,mode,customCover,Map.of());
        }
        Snapshot(DataSet source,Collection<? extends OsmPrimitive> masks,Collection<? extends OsmPrimitive> exclusions,
                 Mode mode,Set<Map<String,String>> customCover,Map<Way,Role> sketches) {
            this.mode=Objects.requireNonNull(mode);
            this.customCover=Set.copyOf(customCover);
            this.masks=new ArrayList<>();explicit=new HashSet<>();overrides=new HashSet<>();data=new DataSet();
            for(OsmPrimitive p:exclusions)overrides.add(p.getPrimitiveId());
            source.getReadLock().lock();
            try {
                List<Node> selectedNodes=new ArrayList<>();
                for(OsmPrimitive p:masks){this.masks.add(p.getPrimitiveId());selectedNodes.addAll(nodes(p));}
                for(OsmPrimitive p:source.getSelected())explicit.add(p.getPrimitiveId());
                double lat=0,lon=0;int count=0;
                for(Node n:selectedNodes)if(n.isLatLonKnown()){lat+=n.lat();lon+=n.lon();count++;}
                if(count==0)throw new IllegalArgumentException("Selected boundaries have no complete coordinates.");
                LocalFrame frame=new LocalFrame(lat/count,lon/count);Envelope env=new Envelope();
                for(Node n:selectedNodes)if(n.isLatLonKnown()){Vec2 v=frame.toLocal(n.lat(),n.lon());env.expandToInclude(v.x,v.y);}
                Vec2 sw=new Vec2(env.getMinX()-180,env.getMinY()-180),ne=new Vec2(env.getMaxX()+180,env.getMaxY()+180);
                BBox bounds=new BBox(frame.lon(sw),frame.lat(sw),frame.lon(ne),frame.lat(ne));
                Set<OsmPrimitive> needed=new LinkedHashSet<>();
                for(Way way:sketches.keySet()){
                    if(way.getDataSet()!=source || way.isDeleted() || way.isIncomplete() || !way.isClosed()
                            || way.hasKeys() || !way.getReferrers().isEmpty() || masks.contains(way))
                        throw new IllegalArgumentException("Clear guides and select standalone, untagged closed ways inside the outline.");
                    guides.put(way.getPrimitiveId(),sketches.get(way));
                    collect(way,needed);
                }
                for(OsmPrimitive p:masks)collect(p,needed);
                for(OsmPrimitive p:exclusions)collect(p,needed);
                for(Way w:source.searchWays(bounds)){
                    if(role(w,customCover)!=null)collect(w,needed);
                    for(OsmPrimitive parent:w.getReferrers())if(parent instanceof Relation && ((Relation)parent).isMultipolygon() && role(parent,customCover)!=null)collect(parent,needed);
                }
                for(Relation rel:source.searchRelations(bounds))if(rel.isMultipolygon() && role(rel,customCover)!=null)collect(rel,needed);
                for(OsmPrimitive p:source.getSelected())if(role(p,customCover)!=null)collect(p,needed);
                List<Node> ns=new ArrayList<>();List<Way> ws=new ArrayList<>();List<Relation> rs=new ArrayList<>();
                for(OsmPrimitive p:needed){if(p instanceof Node)ns.add((Node)p);else if(p instanceof Way)ws.add((Way)p);else if(p instanceof Relation)rs.add((Relation)p);}
                data.clonePrimitives(ns,ws,rs);
            }finally{source.getReadLock().unlock();}
        }
        private static void collect(OsmPrimitive p,Set<OsmPrimitive> needed){
            if(!needed.add(p))return;
            if(p instanceof Way)for(Node n:((Way)p).getNodes())collect(n,needed);
            if(p instanceof Relation)for(RelationMember m:((Relation)p).getMembers())collect(m.getMember(),needed);
        }
        public Read read() { return readSnapshot(data,masks,explicit,overrides,mode,customCover,guides); }
    }
    public static final class Read {
        public final RuralInput input;
        public final LocalFrame frame;
        Read(RuralInput input,LocalFrame frame) { this.input=input;this.frame=frame; }
    }
    public static Role role(OsmPrimitive p) {
        if(p.hasKey("building") && !"no".equals(p.get("building"))) return Role.BUILDING;
        if(p.hasKey("highway")) return "service".equals(p.get("highway")) || "track".equals(p.get("highway"))
                || p.hasKey("service") || Arrays.asList("path","footway","cycleway","bridleway","steps").contains(p.get("highway")) ? Role.DRIVE:Role.ROAD;
        if("water".equals(p.get("natural")) || "riverbank".equals(p.get("waterway")) || "reservoir".equals(p.get("landuse"))) return Role.WATER;
        if(p.hasKey("waterway") && !"no".equals(p.get("waterway"))) return Role.WATERWAY;
        if("wood".equals(p.get("natural")) || "forest".equals(p.get("landuse"))) return Role.FOREST;
        if(Arrays.asList("farmland","meadow","orchard","vineyard","plant_nursery").contains(p.get("landuse"))) return Role.FIELD;
        if(Arrays.asList("farmyard","residential").contains(p.get("landuse"))) return Role.YARD;
        if("grassland".equals(p.get("natural")) || "grass".equals(p.get("landuse"))) return Role.GRASS;
        if(p.hasKey("landuse") || Arrays.asList("scrub","wetland","sand","beach","bare_rock","scree","heath","shingle","glacier").contains(p.get("natural"))
                || Arrays.asList("park","garden","pitch","playground","golf_course","sports_centre","swimming_pool","recreation_ground").contains(p.get("leisure"))
                || Arrays.asList("parking","school","hospital","grave_yard","university","place_of_worship").contains(p.get("amenity"))
                || Arrays.asList("apron","runway","taxiway","helipad").contains(p.get("aeroway"))) return Role.PROTECTED;
        return null;
    }
    private static Role role(OsmPrimitive primitive,Set<Map<String,String>> customCover) {
        Role standard=role(primitive);
        if(standard!=null || customCover.isEmpty())return standard;
        if(!(primitive instanceof Way && ((Way)primitive).isClosed()
                || primitive instanceof Relation && ((Relation)primitive).isMultipolygon()))return null;
        return customCover.stream().anyMatch(tags->primitive.getKeys().entrySet().containsAll(tags.entrySet()))
                ?Role.PROTECTED:null;
    }
    private static Read readSnapshot(DataSet ds,List<PrimitiveId> maskIds,Set<PrimitiveId> explicit,Set<PrimitiveId> overrides,
                                    Mode mode,Set<Map<String,String>> customCover,Map<PrimitiveId,Role> guides) {
        List<OsmPrimitive> masks=new ArrayList<>();List<Node> nodes=new ArrayList<>();
        for(PrimitiveId id:maskIds) {
            OsmPrimitive p=ds.getPrimitiveById(id);
            if(p==null || p.isDeleted() || p.isIncomplete()) throw new IllegalArgumentException("A selected boundary was removed or is incomplete. Select complete geometry again.");
            masks.add(p);nodes.addAll(nodes(p));
        }
        double lat=0,lon=0;int count=0;
        for(Node n:nodes) if(n.isLatLonKnown()) { lat+=n.lat();lon+=n.lon();count++; }
        if(count==0) throw new IllegalArgumentException("Select complete boundary geometry first.");
        LocalFrame frame=new LocalFrame(lat/count,lon/count);
        RoadBlocks.Result blocks;
        Envelope env=new Envelope();
        if(mode==Mode.AREA){
            List<Geometry> outlines=new ArrayList<>();
            for(OsmPrimitive p:masks){
                Geometry outline=area(p,frame);outlines.add(outline);env.expandToInclude(outline.getEnvelopeInternal());
            }
            Geometry combined=union(outlines);
            if(combined.isEmpty())throw new IllegalArgumentException("Select at least one valid closed area.");
            blocks=new RoadBlocks.Result();blocks.faces.addAll(polygons(combined));
        }else{
            List<Feature> selectedRoads=new ArrayList<>();
            for(OsmPrimitive p:masks) {
                if(!(p instanceof Way) || !p.hasKey("highway"))throw new IllegalArgumentException("Selected boundary must be a road way.");
                Feature road=new Feature(id(p),Role.ROAD,line(((Way)p).getNodes(),frame),p.getKeys(),true);
                selectedRoads.add(road);env.expandToInclude(road.geometry.getEnvelopeInternal());
            }
            blocks=RoadBlocks.discover(selectedRoads);
        }
        Geometry mask=union(blocks.faces);
        Vec2 sw=new Vec2(env.getMinX()-180,env.getMinY()-180),ne=new Vec2(env.getMaxX()+180,env.getMaxY()+180);
        BBox bbox=new BBox(frame.lon(sw),frame.lat(sw),frame.lon(ne),frame.lat(ne));
        List<Feature> features=new ArrayList<>();List<String> warnings=new ArrayList<>(blocks.warnings);
        for(Map.Entry<PrimitiveId,Role> guide:guides.entrySet()){
            OsmPrimitive way=ds.getPrimitiveById(guide.getKey());
            Geometry shape=area(way,frame,true);
            if(!(shape instanceof Polygon) || !mask.covers(shape))
                throw new IllegalArgumentException("Draw each guide as a single polygon inside the fill outline.");
            for(Feature other:features)if(intersection(other.geometry,shape).getArea()>0)
                throw new IllegalArgumentException("Guide polygons may touch but cannot overlap.");
            features.add(new Feature(id(way),guide.getValue(),shape,Map.of(),true));
        }
        Set<Way> relationWays=new HashSet<>();
        List<Relation> relations=new ArrayList<>(ds.searchRelations(bbox));
        for(PrimitiveId id:explicit) {OsmPrimitive p=ds.getPrimitiveById(id);if(p instanceof Relation && !relations.contains(p)) relations.add((Relation)p);}
        relations.sort(Comparator.comparingLong(Relation::getUniqueId));
        Geometry influence=GF.toGeometry(env).buffer(180);
        for(Relation r:relations) {
            if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();
            if(r.isDeleted() || !r.isMultipolygon() || role(r,customCover)==null && !overrides.contains(r.getPrimitiveId())) continue;
            for(RelationMember member:r.getMembers()) if(member.isWay()) relationWays.add(member.getWay());
            addFeature(r,frame,explicit,influence,mask,features,warnings,overrides,customCover);
        }
        List<Way> ways=new ArrayList<>(ds.searchWays(bbox));
        for(PrimitiveId id:explicit) {OsmPrimitive p=ds.getPrimitiveById(id);if(p instanceof Way && !ways.contains(p)) ways.add((Way)p);}
        ways.sort(Comparator.comparingLong(Way::getUniqueId));
        for(Way w:ways) {
            if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();
            if(w.isDeleted() || relationWays.contains(w) || role(w,customCover)==null && !overrides.contains(w.getPrimitiveId())) continue;
            addFeature(w,frame,explicit,influence,mask,features,warnings,overrides,customCover);
        }
        return new Read(new RuralInput(mask,features,warnings,blocks.faces,blocks.diagnostics,mode),frame);
    }
    private static void addFeature(OsmPrimitive p,LocalFrame frame,Set<PrimitiveId> explicit,Geometry influence,
            Geometry mask,List<Feature> features,List<String> warnings,Set<PrimitiveId> overrides,Set<Map<String,String>> customCover) {
        Role role=overrides.contains(p.getPrimitiveId())?Role.PROTECTED:role(p,customCover);
        // Below-ground centerlines do not reserve a surface strip; mapped areas still do.
        if((role==Role.ROAD || role==Role.DRIVE || role==Role.WATERWAY)
                && !RoadBlocks.surface(p.getKeys())) return;
        try {
            Geometry g;
            if(p instanceof Way && (role==Role.ROAD || role==Role.DRIVE || role==Role.WATERWAY) && !"yes".equals(p.get("area")))
                g=line(((Way)p).getNodes(),frame);
            else g=area(p,frame);
            if(g.intersects(influence)) features.add(new Feature(id(p),role,g,p.getKeys(),explicit.contains(p.getPrimitiveId())));
        } catch(RuntimeException ex) {
            // Unknown outer members can extend anywhere in the work area; a missing
            // inner is conservatively reserved inside the complete outer instead.
            Geometry blocked=blockedExtent(p,frame,mask);
            if(!blocked.isEmpty()) features.add(new Feature(id(p),Role.BLOCKED,blocked,Collections.emptyMap(),explicit.contains(p.getPrimitiveId())));
            warnings.add(id(p)+": invalid/incomplete protected feature; affected area blocked ("+ex.getMessage()+").");
        }
    }
    private static Geometry blockedExtent(OsmPrimitive primitive,LocalFrame frame,Geometry mask) {
        List<Node> known=nodes(primitive);
        if(primitive instanceof Relation) {
            Relation relation=(Relation)primitive;List<Way> outers=new ArrayList<>();
            for(RelationMember member:relation.getMembers()) if(!"inner".equals(member.getRole())) {
                if(!member.isWay() || member.getWay().isIncomplete()
                        || member.getWay().getNodes().stream().anyMatch(n->n.isIncomplete() || !n.isLatLonKnown())) return mask;
                outers.add(member.getWay());
            }
            if(outers.isEmpty()) return mask;
            // A missing inner ring cannot expand a complete outer. Reserving the whole
            // outer (including the uncertain hole) is conservative without blocking
            // unrelated blocks. Unknown outer members still block the complete mask.
            try {
                List<Geometry> extents=new ArrayList<>();
                for(MultipolygonBuilder.JoinedPolygon joined:MultipolygonBuilder.joinWays(outers)) {
                    Polygon outer=GF.createPolygon(joinedRing(joined,frame));if(!outer.isValid())throw new IllegalArgumentException("invalid outer");extents.add(outer);
                }
                return intersection(mask,union(extents).buffer(.2));
            } catch(RuntimeException ex) {return mask;}
        }
        if(primitive.isIncomplete() || known.stream().anyMatch(n->n.isIncomplete() || !n.isLatLonKnown())) return mask;
        Envelope bounds=new Envelope();for(Node n:known) {Vec2 v=frame.toLocal(n.lat(),n.lon());bounds.expandToInclude(v.x,v.y);}
        return bounds.isNull()?mask:intersection(mask,GF.toGeometry(bounds).buffer(5));
    }
    public static String id(OsmPrimitive p) { return p.getType()+":"+p.getUniqueId(); }
    private static List<Node> nodes(OsmPrimitive p) {
        List<Node> out=new ArrayList<>();
        if(p instanceof Way) out.addAll(((Way)p).getNodes());
        if(p instanceof Relation) for(RelationMember m:((Relation)p).getMembers()) if(m.isWay()) out.addAll(m.getWay().getNodes());
        return out;
    }
    private static Coordinate[] coordinates(List<Node> nodes,LocalFrame frame,boolean closed) {
        return coordinates(nodes,n->{Vec2 v=frame.toLocal(n.lat(),n.lon());return new Coordinate(v.x,v.y);},closed);
    }
    private static Coordinate[] coordinates(List<Node> nodes,Function<Node,Coordinate> project,boolean closed) {
        if(nodes.size()<(closed?4:2)) throw new IllegalArgumentException("missing ring/line nodes");
        List<Coordinate> cs=new ArrayList<>();
        for(Node n:nodes) {
            if(n.isIncomplete() || !n.isLatLonKnown()) throw new IllegalArgumentException("missing node coordinates");
            Coordinate c=project.apply(n);
            if(cs.isEmpty() || !cs.get(cs.size()-1).equals2D(c)) cs.add(c);
        }
        if(closed && !cs.get(0).equals2D(cs.get(cs.size()-1))) throw new IllegalArgumentException("unclosed ring");
        return cs.toArray(new Coordinate[0]);
    }
    private static LineString line(List<Node> nodes,LocalFrame frame) { return GF.createLineString(coordinates(nodes,frame,false)); }
    private static LinearRing joinedRing(MultipolygonBuilder.JoinedPolygon joined,LocalFrame frame) {
        return joinedRing(joined,n->{Vec2 v=frame.toLocal(n.lat(),n.lon());return new Coordinate(v.x,v.y);});
    }
    private static LinearRing joinedRing(MultipolygonBuilder.JoinedPolygon joined,Function<Node,Coordinate> project) {
        // JOSM JoinedPolygon omits the duplicate closing node.
        List<Node> nodes=new ArrayList<>(joined.getNodes());
        if(!nodes.isEmpty() && nodes.get(0)!=nodes.get(nodes.size()-1)) nodes.add(nodes.get(0));
        return GF.createLinearRing(coordinates(nodes,project,true));
    }
    private static Geometry area(OsmPrimitive p,LocalFrame frame) {
        return area(p,frame,false);
    }
    public static Geometry strictArea(OsmPrimitive p,LocalFrame frame) {
        return area(p,frame,true);
    }
    private static Geometry area(OsmPrimitive p,LocalFrame frame,boolean strict) {
        return area(p,n->{Vec2 v=frame.toLocal(n.lat(),n.lon());return new Coordinate(v.x,v.y);},strict,false);
    }
    public static Geometry projectedArea(OsmPrimitive p,Function<Node,Coordinate> project) {
        try {
            return area(p,project,true,true);
        } catch (MultipolygonBuilder.JoinedPolygonCreationException | TopologyException ex) {
            throw new IllegalArgumentException(ex.getMessage(),ex);
        }
    }
    private static Geometry area(OsmPrimitive p,Function<Node,Coordinate> project,boolean strict,boolean boundaryMembersOnly) {
        Geometry result;
        if(p instanceof Way) {
            Way w=(Way)p;if(!w.isClosed()) throw new IllegalArgumentException("open area way");
            result=GF.createPolygon(coordinates(w.getNodes(),project,true));
        } else if(p instanceof Relation) {
            Relation r=(Relation)p;
            if(!r.isMultipolygon()) throw new IllegalArgumentException("an area relation is required");
            if(r.hasIncompleteMembers() && !boundaryMembersOnly) throw new IllegalArgumentException("incomplete multipolygon");
            Pair<List<MultipolygonBuilder.JoinedPolygon>,List<MultipolygonBuilder.JoinedPolygon>> joined;
            if(boundaryMembersOnly) {
                List<Way> outer=new ArrayList<>(),inner=new ArrayList<>();
                for(RelationMember member:r.getMembers()) {
                    if(!Set.of("","outer","inner").contains(member.getRole())) continue;
                    if(!member.isWay() || !member.getWay().isUsable())
                        throw new IllegalArgumentException("incomplete boundary ring");
                    ("inner".equals(member.getRole())?inner:outer).add(member.getWay());
                }
                joined=new Pair<>(MultipolygonBuilder.joinWays(outer),MultipolygonBuilder.joinWays(inner));
            } else joined=MultipolygonBuilder.joinWays(r);
            List<Polygon> outers=new ArrayList<>();List<LinearRing> inners=new ArrayList<>();
            for(MultipolygonBuilder.JoinedPolygon outer:joined.a) outers.add(GF.createPolygon(joinedRing(outer,project)));
            for(MultipolygonBuilder.JoinedPolygon inner:joined.b) inners.add(joinedRing(inner,project));
            List<Geometry> parts=new ArrayList<>();Set<LinearRing> assigned=new HashSet<>();
            for(Polygon outer:outers) {
                List<LinearRing> holes=new ArrayList<>();
                for(LinearRing hole:inners) if(outer.covers(GF.createPolygon(hole))) { holes.add(hole);assigned.add(hole); }
                parts.add(GF.createPolygon((LinearRing)outer.getExteriorRing(),holes.toArray(new LinearRing[0])));
            }
            if(assigned.size()!=inners.size() || parts.isEmpty()) throw new IllegalArgumentException("unassigned inner or missing outer");
            result=strict?GF.createMultiPolygon(parts.toArray(new Polygon[0])):union(parts);
        } else throw new IllegalArgumentException("area required");
        if(result.isEmpty()) throw new IllegalArgumentException("empty polygon");
        TopologyValidationError error=new IsValidOp(result).getValidationError();
        if(error!=null) throw new IllegalArgumentException(strict?error.getMessage():"invalid polygon");
        return result;
    }
}
