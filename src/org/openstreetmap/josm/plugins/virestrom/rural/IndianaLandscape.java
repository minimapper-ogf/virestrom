package org.openstreetmap.josm.plugins.virestrom.rural;

import java.util.*;
import org.locationtech.jts.algorithm.locate.IndexedPointInAreaLocator;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.geom.util.AffineTransformation;
import org.locationtech.jts.geom.util.LineStringExtracter;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralInput.Feature;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralInput.Role;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralPlan.Candidate;
import org.openstreetmap.josm.plugins.virestrom.rural.RuralSettings.Kind;

import static org.openstreetmap.josm.plugins.virestrom.rural.RuralGeometry.*;
import static org.openstreetmap.josm.plugins.virestrom.rural.RuralSettings.IndianaParameter.*;

/** Reserve homesites and landscape features, then fill the continuous remaining cropland. */
final class IndianaLandscape {
    private static final Set<String> HOMES = Set.of("house","detached","residential","farm","bungalow",
            "semidetached_house","terrace","apartments","static_caravan");
    private static final Set<String> FARM_BUILDINGS=Set.of("barn","silo","farm_auxiliary","cowshed","stable","sty","granary");
    private static final Set<String> ACCESS_ROADS = Set.of("service","track","living_street","unclassified",
            "residential","tertiary","secondary","primary","road","trunk");
    private final RuralInput input;
    private final RuralSettings settings;
    private final Runnable check;
    private final long seed;
    private final Geometry buildings;

    IndianaLandscape(RuralInput input, RuralSettings settings, long seed, Runnable check) {
        this.input = input;
        this.settings = settings;
        this.seed = seed;
        this.check = check;
        buildings = buildingClearance(input, settings);
    }

    static Geometry buildingClearance(RuralInput input, RuralSettings settings) {
        List<Geometry> footprints = new ArrayList<>();
        for (Feature feature : input.features) if (feature.role == Role.BUILDING)
            footprints.add(settings.clearance == 0 ? feature.geometry : outset(feature.geometry, settings.clearance));
        return union(footprints);
    }

    List<Candidate> generate(Polygon face, Geometry available, long id, List<String> warnings, List<Polygon> lotOutlines) {
        List<Feature> context = input.near(face, 180);
        List<Feature> roads = new ArrayList<>(), homes = new ArrayList<>(), waterways = new ArrayList<>();
        List<Geometry> water = new ArrayList<>(), mappedYards = new ArrayList<>(), dividerRoads=new ArrayList<>();
        for (Feature feature : context) {
            if (frontageRoad(feature)) roads.add(feature);
            if(feature.geometry instanceof LineString && RoadBlocks.surface(feature.tags)
                    && (feature.role==Role.ROAD || frontageRoad(feature)))dividerRoads.add(feature.geometry);
            if (feature.role == Role.YARD) mappedYards.add(feature.geometry);
            if (feature.role == Role.BUILDING && face.covers(feature.geometry.getInteriorPoint())) homes.add(feature);
            if (feature.role == Role.WATER || feature.role == Role.WATERWAY && RoadBlocks.surface(feature.tags)) {
                waterways.add(feature);
                water.add(feature.geometry);
            }
        }
        if(!mappedYards.isEmpty()){
            Geometry mapped=union(mappedYards);
            homes.removeIf(home->mapped.covers(home.geometry.getInteriorPoint()));
        }
        Random random = new Random(mix(id ^ seed));
        Geometry waters=union(water);
        List<Homesite> sites=yards(homes,available,roads,waters,random,warnings);
        sites.sort(Comparator.comparing((Homesite site)->!site.farmClues)
                .thenComparingLong(site->mix(site.id^seed)));
        double expected=sites.size()*settings.indiana.farmHomes/100.0;
        int farmCount=(int)Math.floor(expected+new Random(mix(id ^ seed ^ 905)).nextDouble());
        List<LineString> farmAccess=new ArrayList<>();
        List<Geometry> farmyards=new ArrayList<>();
        for(Homesite site:sites.subList(0,farmCount)){
            farmAccess.add(GF.createLineString(new Coordinate[]{site.front.point,site.house.getInteriorPoint().getCoordinate()}));
            farmyards.add(site.yard);
        }
        List<Property> properties=properties(sites,farmCount,available);
        List<Geometry> residential=new ArrayList<>(farmyards);
        List<Geometry> residentialLots=new ArrayList<>();
        List<Geometry> pastures=new ArrayList<>();
        for(Property property:properties){
            residential.add(property.yard);
            residentialLots.add(property.lot);
            lotOutlines.add(property.lot);
            if(property.meadow!=null)pastures.add(property.meadow);
        }
        Geometry yards=union(residential);
        Geometry potential = areal(difference(areal(available), union(List.of(yards, buildings))));
        List<Candidate> candidates = new ArrayList<>();
        List<Geometry> woodHints=new ArrayList<>(),fieldHints=new ArrayList<>();
        for(Feature feature:context){
            if(!face.getEnvelopeInternal().intersects(feature.geometry.getEnvelopeInternal()))continue;
            if(feature.role==Role.WOOD_GUIDE)woodHints.add(feature.geometry);
            if(feature.role==Role.LOT_GUIDE)fieldHints.add(feature.geometry);
        }
        IndianaWater vegetation = new IndianaWater(settings.indiana, check);
        double angle = surveyAngle(roads, face);
        Geometry riparianWood = vegetation.cover(waterways, face, seed, true);
        riparianWood = woodedShoulders(riparianWood,potential,angle,random);
        Geometry riparianGrass = vegetation.cover(waterways, face, seed, false);
        Geometry openGround=areal(difference(potential,union(List.of(riparianWood,riparianGrass))));
        List<Geometry> accessRoads=new ArrayList<>();
        List<Geometry> blockRoads=new ArrayList<>();
        for(Feature road:roads){
            accessRoads.add(road.geometry);
            if(road.role==Role.ROAD && road.geometry.getEnvelopeInternal().intersects(face.getEnvelopeInternal()))
                blockRoads.add(road.geometry);
        }
        IndianaParcels planner=new IndianaParcels(face,union(accessRoads),waters,settings.roadInset,angle,
                new Random(random.nextLong()),check,settings.indiana.value(FARM));
        Geometry surveyGround=blockRoads.isEmpty()?face:areal(difference(face,union(blockRoads).buffer(.20,2)));
        surveyGround=areal(difference(surveyGround,union(residentialLots)));
        IndianaParcels.Plan survey=planner.generate(surveyGround,farmAccess,union(farmyards),fieldHints);
        for(IndianaParcels.Parcel parcel:survey.parcels)lotOutlines.add(parcel.shape);
        Geometry grassProperties=areal(intersection(openGround,union(pastures)));
        Geometry groveGround=areal(difference(openGround,grassProperties));
        Geometry groves=woodlots(groveGround,roads,angle,survey,new Random(random.nextLong()),woodHints,union(fieldHints));
        Geometry banks=areal(intersection(potential,riparianWood));
        Geometry wood=union(List.of(banks,groves));
        Geometry remaining=areal(difference(potential,wood));
        Geometry groveMeadows=IndianaWoodMeadow.create(groves,remaining,seed,check);
        Geometry grass=areal(intersection(remaining,union(List.of(riparianGrass,groveMeadows))));
        grass=areal(difference(grass,grassProperties));
        remaining=areal(difference(remaining,union(List.of(grassProperties,grass))));
        Geometry setback=IndianaMargins.roadSetback(union(dividerRoads));
        Geometry dividers=IndianaMargins.generate(survey.holdingEdges,remaining,wood,setback,
                settings.indiana.dividers,random,check);
        add(candidates,id,Kind.RESIDENTIAL,yards,"Inferred road-front yard");
        add(candidates,id,Kind.WOOD,banks,"Wooded bank");
        add(candidates,id,Kind.WOOD,groves,"Woodlot");
        add(candidates,id,Kind.MEADOW,grassProperties,"Road-front residential meadow");
        add(candidates,id,Kind.MEADOW,union(List.of(grass,dividers)),"Grassy banks, meadows and field margins");
        Geometry crop=areal(difference(remaining,dividers));
        if(settings.indiana.separateFields){
            for(IndianaParcels.Parcel parcel:survey.parcels){
                check.run();
                Geometry field=areal(intersection(crop,parcel.shape));
                if(field.isEmpty())continue;
                add(candidates,id,Kind.CROP,field,"Farm lot");
                crop=areal(difference(crop,parcel.shape));
            }
        }
        add(candidates,id,Kind.CROP,crop,"Continuous farmland");
        return candidates;
    }

    private List<Homesite> yards(List<Feature> buildings, Geometry available, List<Feature> roads,
                           Geometry water, Random random, List<String> warnings) {
        List<Homesite> yards = new ArrayList<>();
        int skipped = 0, inferred = 0;
        for (Feature home : buildings) {
            check.run();
            String type = home.tags.getOrDefault("building","");
            boolean explicit = HOMES.contains(type);
            if (!explicit && !plausibleHome(home, buildings)) continue;
            Point center = home.geometry.getCentroid();
            Frontage front = frontage(home, roads, water, explicit ? 300 : 85);
            if (front == null) {
                if (explicit) skipped++;
                continue;
            }
            AffineTransformation local = AffineTransformation.translationInstance(-front.point.x,-front.point.y)
                    .compose(AffineTransformation.rotationInstance(-front.angle));
            Envelope footprint = local.transform(home.geometry).getEnvelopeInternal();
            double sign = local.transform(center).getCoordinate().y < 0 ? -1 : 1;
            double rear = Math.max(Math.abs(footprint.getMinY()),Math.abs(footprint.getMaxY()));
            boolean farmClues="farm".equals(type);
            for (Feature outbuilding : buildings) {
                if (outbuilding == home || HOMES.contains(outbuilding.tags.getOrDefault("building",""))
                        || outbuilding.geometry.distance(home.geometry) > 34) continue;
                Envelope accessory = local.transform(outbuilding.geometry).getEnvelopeInternal();
                if (sign * accessory.centre().y < 0) continue;
                farmClues|=FARM_BUILDINGS.contains(outbuilding.tags.getOrDefault("building",""));
                footprint.expandToInclude(accessory);
                rear = Math.max(rear,Math.abs(accessory.centre().y) + accessory.getHeight()/2);
            }
            double scale = settings.indiana.yardScale / 100.0;
            double margin = scale*(14+random.nextDouble()*15);
            double depth = rear+scale*(24+random.nextDouble()*30);
            Polygon envelope=(Polygon)yardOutline(footprint,sign,margin,depth,random);
            Polygon localYard=IndianaEdges.yard(envelope,footprint,sign,margin,
                    new Random(geometryId(home.geometry)^seed));
            Geometry shape = AffineTransformation.rotationInstance(front.angle)
                    .compose(AffineTransformation.translationInstance(front.point.x,front.point.y)).transform(localYard);
            boolean placed=false;
            for (Polygon piece : polygons(intersection(shape,available))) {
                if (piece.covers(home.geometry) && piece.isWithinDistance(GF.createPoint(front.point),front.inset+3)) {
                    yards.add(new Homesite(home.geometry,piece,front,farmClues));
                    if (!explicit) inferred++;
                    placed=true;
                    break;
                }
            }
            if (!placed && explicit) skipped++;
        }
        if (skipped>0) warnings.add(skipped+(skipped==1?" house had":" houses had")+" no clear frontage inside the outline.");
        if (inferred>0) warnings.add(inferred+(inferred==1?" yard uses":" yards use")+" unclassified building footprints. Review their use.");
        return yards;
    }

    private static Geometry yardOutline(Envelope footprint,double sign,double margin,double depth,Random random){
        double bias=margin*(random.nextDouble()-.5);
        double left=footprint.getMinX()-margin+bias,right=footprint.getMaxX()+margin+bias;
        double frontDepth=sign>0?footprint.getMinY():-footprint.getMaxY();
        if(frontDepth>66 && random.nextDouble()<.8){
            double step=Math.max(24,frontDepth-10-margin*.4);
            double laneWidth=Math.max(26,(right-left)*(.46+random.nextDouble()*.25));
            double center=Math.max(left+laneWidth/2,Math.min(right-laneWidth/2,0));
            return union(List.of(GF.toGeometry(new Envelope(center-laneWidth/2,center+laneWidth/2,-4*sign,step*sign)),
                    GF.toGeometry(new Envelope(left,right,step*sign,depth*sign))));
        }
        if(random.nextDouble()<.56){
            double inset=margin*(.32+.48*random.nextDouble());
            double step=depth-(11+random.nextDouble()*12);
            double rearLeft=random.nextBoolean()?left+inset:left;
            double rearRight=rearLeft==left?right-inset:right;
            return union(List.of(GF.toGeometry(new Envelope(left,right,-4*sign,step*sign)),
                    GF.toGeometry(new Envelope(rearLeft,rearRight,step*sign,depth*sign))));
        }
        return GF.toGeometry(new Envelope(left,right,-4*sign,depth*sign));
    }

    static boolean isHome(Feature feature, List<Feature> neighbors) {
        return HOMES.contains(feature.tags.getOrDefault("building","")) || plausibleHome(feature,neighbors);
    }

    private static boolean plausibleHome(Feature building, List<Feature> neighbors) {
        if (!"yes".equals(building.tags.get("building")) || building.geometry.getArea()<75 || building.geometry.getArea()>320)
            return false;
        for (Feature other : neighbors) {
            if (other == building || !building.geometry.isWithinDistance(other.geometry,35)) continue;
            String type = other.tags.getOrDefault("building","");
            if (HOMES.contains(type) || "silo".equals(type) || "barn".equals(type)
                    || other.geometry.getArea()>1.4*building.geometry.getArea()) return false;
        }
        return true;
    }

    private static boolean frontageRoad(Feature feature) {
        if (!(feature.geometry instanceof LineString) || !RoadBlocks.surface(feature.tags)) return false;
        String highway = feature.tags.getOrDefault("highway","");
        return ACCESS_ROADS.contains(highway) && !"driveway".equals(feature.tags.get("service"));
    }

    private static final class Homesite {
        final long id;
        final Geometry house;
        final Polygon yard;
        final Frontage front;
        final boolean farmClues;
        Homesite(Geometry house,Polygon yard,Frontage front,boolean farmClues){
            this.id=geometryId(house);this.house=house;this.yard=yard;this.front=front;this.farmClues=farmClues;
        }
    }

    private static final class Frontage {
        final Coordinate point;
        final double angle, inset;
        Frontage(Coordinate point, double angle, double inset) {
            this.point=point;this.angle=angle;this.inset=inset;
        }
    }

    private Frontage frontage(Feature home, List<Feature> roads, Geometry water, double maxDistance) {
        Coordinate center = home.geometry.getCentroid().getCoordinate();
        double homeAngle = bearing(home.geometry.getCoordinates());
        double best = Double.POSITIVE_INFINITY;
        Frontage front = null;
        for (Feature road : roads) {
            double inset=RuralEngine.corridorWidth(road,settings);
            if (!road.geometry.isWithinDistance(home.geometry,maxDistance)) continue;
            LengthIndexedLine line = new LengthIndexedLine(road.geometry);
            double at = line.project(center);
            Coordinate point = line.extractPoint(at);
            double distance = center.distance(point);
            if (distance <= inset || distance > maxDistance) continue;
            Coordinate before=line.extractPoint(at-15), after=line.extractPoint(at+15);
            if (before.equals2D(after)) continue;
            double angle=Math.atan2(after.y-before.y,after.x-before.x);
            double score=distance + 14*Math.abs(Math.sin(2*(angle-homeAngle)));
            if (score>=best || water.intersects(GF.createLineString(new Coordinate[]{center,point}))) continue;
            front=new Frontage(point, angle, inset);
            best=score;
        }
        return front;
    }

    private static double surveyAngle(List<Feature> roads, Polygon face) {
        Geometry context=face.buffer(180);
        List<LineString> sections=new ArrayList<>();
        for (Feature road : roads)
            if (road.role==Role.ROAD) LineStringExtracter.getLines(intersection(road.geometry,context),sections);
        if(sections.isEmpty())for (Feature road:roads) LineStringExtracter.getLines(intersection(road.geometry,context),sections);
        if (sections.isEmpty()) return bearing(face.getExteriorRing().getCoordinates());
        double east=0,north=0;
        for (LineString line:sections) {
            double angle=bearing(line.getCoordinates()), weight=line.getLength();
            east+=Math.cos(4*angle)*weight;north+=Math.sin(4*angle)*weight;
        }
        return Math.atan2(north,east)/4;
    }

    private static double bearing(Coordinate[] points) {
        double x=0,y=0;
        for (int i=1;i<points.length;i++) {
            double dx=points[i].x-points[i-1].x,dy=points[i].y-points[i-1].y;
            double weight=Math.hypot(dx,dy), angle=Math.atan2(dy,dx);
            x+=weight*Math.cos(4*angle);y+=weight*Math.sin(4*angle);
        }
        return Math.atan2(y,x)/4;
    }

    // Fit a broad stand to the guide, retaining the survey orientation when it fits well.
    // Score by overlap rather than clipping to the sketch, so edges can wander past it.
    private Geometry suggestedWoods(Geometry available,Geometry hint,double angle){
        Geometry target=areal(intersection(available,hint));
        if(target.isEmpty())return empty();
        Random random=new Random(mix(seed^geometryId(hint)));
        Geometry rectangle=org.locationtech.jts.algorithm.MinimumDiameter.getMinimumRectangle(target);
        double guideAngle=bearing(rectangle.getCoordinates());
        // A bounding box can span a large clearing in a bent or U-shaped guide.
        // Allow some spill past its sides without filling the whole clearing.
        Geometry ground=available;
        if(hint.getArea()<.65*rectangle.getArea()){
            double reach=Math.max(15,.35*hint.getArea()/hint.getLength());
            ground=areal(intersection(available,hint.buffer(reach,3)));
        }
        double coverage=.60+.15*random.nextDouble();
        boolean split=target.getArea()>40000 && random.nextDouble()<.38;
        double bestScore=-Double.MAX_VALUE;
        Geometry best=empty();
        for(int trial=0;trial<8;trial++){
            check.run();
            double direction=trial<5?angle:guideAngle;
            AffineTransformation local=AffineTransformation.rotationInstance(-direction);
            AffineTransformation world=AffineTransformation.rotationInstance(direction);
            Envelope bounds=local.transform(target).getEnvelopeInternal();
            double width=bounds.getWidth(),height=bounds.getHeight();
            boolean across=width>=height;
            double fraction=split?.40+.20*random.nextDouble():1;
            List<Geometry> stands=new ArrayList<>();
            for(int i=0;i<(split?2:1);i++){
                double share=i==0?fraction:1-fraction;
                double offset=i==0?(fraction-1)/2:fraction/2;
                double w=width*(across?share:1),h=height*(across?1:share);
                double x=bounds.centre().x+(across?offset*width:0)+w*(random.nextDouble()-.5)*.24;
                double y=bounds.centre().y+(across?0:offset*height)+h*(random.nextDouble()-.5)*.24;
                w=Math.max(35,w*(.74+.21*random.nextDouble()));
                h=Math.max(35,h*(.74+.21*random.nextDouble()));
                Polygon shape=(Polygon)steppedPatch(x,y,w,h,random);
                stands.add(world.transform(IndianaEdges.woodlot(shape,Math.min(w,h),random)));
            }
            // A road or exclusion can split a proposal. Keep only the two most useful pieces.
            List<Polygon> pieces=polygons(intersection(ground,union(stands)));
            Map<Polygon,Double> overlap=new IdentityHashMap<>();
            for(Polygon piece:pieces)overlap.put(piece,intersection(piece,target).getArea());
            pieces.removeIf(piece->overlap.get(piece)<=0);
            pieces.sort(Comparator.comparingDouble((Polygon piece)->overlap.get(piece)).reversed());
            if(pieces.isEmpty())continue;
            Polygon first=pieces.get(0);
            boolean pair=pieces.size()>1 && overlap.get(pieces.get(1))>.18*overlap.get(first);
            double covered=overlap.get(first)+(pair?overlap.get(pieces.get(1)):0);
            double area=first.getArea()+(pair?pieces.get(1).getArea():0);
            double score=-Math.abs(covered-coverage*target.getArea())-.45*(area-covered);
            if(score>bestScore){
                bestScore=score;
                best=pair?union(pieces.subList(0,2)):first;
            }
        }
        return best;
    }

    private Geometry woodlots(Geometry available,List<Feature> roads,double angle,IndianaParcels.Plan survey,
                              Random slots,List<Geometry> woodHints,Geometry fieldHints) {
        if(settings.indiana.woodlots==0 && woodHints.isEmpty())return empty();
        List<Geometry> lots=new ArrayList<>(), streets=new ArrayList<>();
        for(Feature road:roads)streets.add(road.geometry);
        AffineTransformation local=AffineTransformation.rotationInstance(-angle);
        AffineTransformation world=AffineTransformation.rotationInstance(angle);
        for(Geometry hint:woodHints){
            Geometry suggested=suggestedWoods(available,hint,angle);
            if(!suggested.isEmpty())lots.add(suggested);
        }
        if(settings.indiana.woodlots==0)return union(lots);
        Geometry frontage=local.transform(union(streets)).buffer(settings.roadInset+8);
        for (Polygon block : polygons(available)) {
            check.run();
            Polygon parcel=(Polygon)local.transform(block);
            Envelope bounds=parcel.getEnvelopeInternal();
            IndexedPointInAreaLocator inside=new IndexedPointInAreaLocator(parcel);
            List<LineString> roadside=new ArrayList<>();
            LineStringExtracter.getLines(intersection(parcel.getExteriorRing(),frontage),roadside);
            if(block.getArea()<18_000)continue;
            List<Coordinate> corners=new ArrayList<>();
            for(Coordinate junction:survey.junctions)if(block.covers(GF.createPoint(junction)))
                corners.add(local.transform(junction,new Coordinate()));
            int attempts=Math.min(14,Math.max(2,(int)(block.getArea()/155_000)));
            double[] priorities=new double[attempts];
            for(int i=0;i<attempts;i++)priorities[i]=slots.nextDouble();
            // Use the same candidates in the same order at each frequency.
            Arrays.sort(priorities);
            for(double priority:priorities){
                if(priority>=settings.indiana.woodlots/100.0)break;
                Random random=new Random(mix(Double.doubleToLongBits(priority)));
                double size=random.nextDouble()<.19?1.6:1;
                double w=size*(47+random.nextDouble()*125), h=size*(47+random.nextDouble()*137);
                double scale=settings.indiana.value(GROVE)/120;
                w*=scale;h*=scale;
                Geometry lot;
                Geometry woodlandParcel=null;
                boolean junctionLot=!corners.isEmpty() && random.nextDouble()<.88;
                boolean roadsideLot=!junctionLot && !roadside.isEmpty() && random.nextDouble()<settings.indiana.value(ROADSIDE)/100;
                if(junctionLot){
                    Coordinate corner=corners.get(random.nextInt(corners.size()));
                    if(random.nextDouble()<.24){
                        Point point=GF.createPoint(world.transform(corner,new Coordinate()));
                        for(IndianaParcels.Parcel smallLot:survey.parcels)
                            if(smallLot.shape.getArea()<85*IndianaParcels.ACRE && smallLot.shape.isWithinDistance(point,.1)){
                                woodlandParcel=smallLot.shape;
                                Coordinate center=local.transform(smallLot.shape.getInteriorPoint().getCoordinate(),new Coordinate());
                                corner=new Coordinate(corner.x+.34*(center.x-corner.x),corner.y+.34*(center.y-corner.y));
                                w=Math.max(w,scale*(285+random.nextDouble()*115));
                                h=Math.max(h,scale*(255+random.nextDouble()*100));
                                break;
                            }
                    }
                    lot=steppedPatch(corner.x,corner.y,w,h,random);
                }else if(roadsideLot){
                    LineString edge=roadside.get(random.nextInt(roadside.size()));
                    if(edge.getLength()<35)continue;
                    var index=new LengthIndexedLine(edge);
                    double at=edge.getLength()*(.15+.7*random.nextDouble());
                    Coordinate center=index.extractPoint(at);
                    Coordinate a=index.extractPoint(at-13),b=index.extractPoint(at+13);
                    boolean alongX=Math.abs(b.x-a.x)>Math.abs(b.y-a.y);
                    double dx=alongX?0:w*.38,dy=alongX?h*.38:0;
                    if(inside.locate(new Coordinate(center.x+dx,center.y+dy))!=Location.INTERIOR){dx=-dx;dy=-dy;}
                    lot=steppedPatch(center.x+dx,center.y+dy,w,h,random);
                }else{
                    double x=bounds.getMinX()+bounds.getWidth()*random.nextDouble();
                    double y=bounds.getMinY()+bounds.getHeight()*random.nextDouble();
                    lot=steppedPatch(x,y,w,h,random);
                }
                Polygon outline=(Polygon)lot;
                Geometry worldLot=world.transform(IndianaEdges.woodlot(outline,Math.min(w,h),new Random(geometryId(outline)^seed)));
                if(woodlandParcel!=null)worldLot=areal(intersection(worldLot,woodlandParcel));
                Geometry clipped=areal(intersection(block,worldLot));
                if(!roadsideLot && (worldLot.getArea()-clipped.getArea()>1e-4
                        || block.getBoundary().isWithinDistance(worldLot,4)))continue;
                double minimum=woodlandParcel==null?.60*w*h:35_000*scale*scale;
                // Leave the openings in a guided stand free of scattered infill.
                if(woodHints.stream().anyMatch(clipped::intersects))continue;
                if(!fieldHints.isEmpty() && clipped.intersects(fieldHints)){
                    double overlap=intersection(clipped,fieldHints).getArea()/clipped.getArea();
                    if(random.nextDouble()<.92*Math.sqrt(overlap))continue;
                }
                if(clipped.getArea()>=minimum && lots.stream().noneMatch(old->old.isWithinDistance(clipped,18)))
                    lots.add(clipped);
            }
        }
        return union(lots);
    }

    private Geometry woodedShoulders(Geometry wood,Geometry potential,double angle,Random random){
        List<Geometry> shoulders=new ArrayList<>();
        AffineTransformation local=AffineTransformation.rotationInstance(-angle);
        AffineTransformation world=AffineTransformation.rotationInstance(angle);
        for(Polygon patch:polygons(wood)){
            check.run();
            if(patch.getArea()<14_000)continue;
            LineString boundary=patch.getExteriorRing();
            LengthIndexedLine edge=new LengthIndexedLine(boundary);
            int attempts=Math.min(14,(int)(boundary.getLength()/170));
            for(int i=0;i<attempts;i++){
                if(random.nextDouble()>=settings.indiana.value(SHOULDERS)/100)continue;
                Coordinate point=local.transform(edge.extractPoint(boundary.getLength()*random.nextDouble()),new Coordinate());
                double width=26+random.nextDouble()*90, depth=22+random.nextDouble()*66;
                Polygon outline=(Polygon)GF.toGeometry(new Envelope(point.x-width/2,point.x+width/2,
                        point.y-depth/2,point.y+depth/2));
                Geometry box=world.transform(IndianaEdges.woodlot(outline,Math.min(width,depth)*.7,new Random(geometryId(outline)^seed)));
                Geometry clipped=areal(intersection(potential,box));
                if(clipped.getArea()<.75*box.getArea())continue;
                double overlap=intersection(clipped,patch).getArea()/clipped.getArea();
                if(overlap>.22 && overlap<.69)shoulders.add(clipped);
            }
        }
        shoulders.add(wood);
        return union(shoulders);
    }

    private static Geometry steppedPatch(double x,double y,double width,double height,Random random){
        double left=x-width/2,right=x+width/2,bottom=y-height/2,top=y+height/2;
        Geometry core=GF.toGeometry(new Envelope(left,right,bottom,top));
        if(random.nextDouble()<.44)return core;
        double step=height*(.24+.42*random.nextDouble());
        double extension=width*(.12+.26*random.nextDouble());
        return union(List.of(core,GF.toGeometry(random.nextBoolean()
                ? new Envelope(left-extension,left,bottom,bottom+step)
                : new Envelope(right,right+extension,top-step,top))));
    }

    private static final class Property {
        final Polygon lot,yard,meadow;
        Property(Polygon lot,Polygon yard,Polygon meadow){
            this.lot=lot;this.yard=yard;this.meadow=meadow;
        }
    }

    private List<Property> properties(List<Homesite> sites,int farmCount,Geometry available){
        List<Property> properties=new ArrayList<>();
        for(Homesite site:sites.subList(farmCount,sites.size())){
            check.run();
            Frontage front=site.front;
            Random random=new Random(mix(site.id^seed^77));
            AffineTransformation local=AffineTransformation.translationInstance(-front.point.x,-front.point.y)
                    .compose(AffineTransformation.rotationInstance(-front.angle));
            AffineTransformation world=AffineTransformation.rotationInstance(front.angle)
                    .compose(AffineTransformation.translationInstance(front.point.x,front.point.y));
            Envelope yard=local.transform(site.yard).getEnvelopeInternal();
            Coordinate home=local.transform(site.house.getInteriorPoint().getCoordinate(),new Coordinate());
            double sign=home.y<0?-1:1;
            double acres=random.nextDouble()<.12?5+5*random.nextDouble():1+4*Math.pow(random.nextDouble(),1.65);
            acres*=settings.indiana.value(HOME)/HOME.initial;
            double width=Math.sqrt(acres*IndianaParcels.ACRE)*(.82+.38*random.nextDouble());
            double side=.20+.60*random.nextDouble();
            double left=Math.min(yard.getMinX(),home.x-width*side);
            double right=Math.max(yard.getMaxX(),home.x+width*(1-side));
            double maxDepth=265;
            for(Homesite other:sites){
                if(site==other)continue;
                Coordinate neighbor=local.transform(other.house.getInteriorPoint().getCoordinate(),new Coordinate());
                Coordinate gate=local.transform(other.front.point,new Coordinate());
                if(Math.abs(gate.y)>28){
                    if(neighbor.y*sign>home.y*sign && neighbor.x>left && neighbor.x<right)
                        maxDepth=Math.min(maxDepth,sign*(home.y+neighbor.y)/2);
                    continue;
                }
                if(neighbor.y*sign<=0)continue;
                // Nearby houses share a frontage edge at an uneven point in the interval.
                double offset=.20*(2*new Random(mix(site.id^other.id^seed)).nextDouble()-1);
                double ratio=.5+(site.id<other.id?offset:-offset);
                double gap=neighbor.x-home.x;
                double edge=home.x+gap*ratio;
                if(gap<0)left=Math.min(yard.getMinX(),Math.max(left,edge));
                else right=Math.max(yard.getMaxX(),Math.min(right,edge));
            }
            double rear=sign>0?yard.getMaxY():-yard.getMinY();
            double depth=Math.min(maxDepth,Math.max(rear,front.inset+acres*IndianaParcels.ACRE/(right-left)));
            if(depth<rear || right-left<24){
                properties.add(new Property(site.yard,site.yard,null));
                continue;
            }
            Polygon localLot=IndianaEdges.homesiteLot(left,right,depth,random);
            if(sign<0)localLot=(Polygon)AffineTransformation.scaleInstance(1,-1).transform(localLot);
            Geometry envelope=world.transform(localLot);
            List<Geometry> occupied=new ArrayList<>();
            for(Homesite other:sites)
                if(site!=other && envelope.getEnvelopeInternal().intersects(other.yard.getEnvelopeInternal()))
                    occupied.add(other.yard);
            Geometry proposal=difference(envelope,union(occupied));
            for(Property neighbor:properties)if(proposal.getEnvelopeInternal().intersects(neighbor.lot.getEnvelopeInternal()))
                proposal=difference(proposal,neighbor.lot);
            // Start with the original developed yard, which can share existing yard boundaries.
            Geometry expanded=union(List.of(site.yard,intersection(proposal,available)));
            Polygon lot=site.yard;
            for(Polygon piece:polygons(expanded))
                if(piece.covers(site.yard)){lot=piece;break;}
            properties.add(developLot(site,lot,local,world,yard,sign));
        }
        return properties;
    }

    private static Property developLot(Homesite site,Polygon lot,AffineTransformation local,AffineTransformation world,
                                       Envelope yard,double sign){
        if(lot.getArea()<2*site.yard.getArea())return new Property(lot,lot,null);

        Geometry shaped=local.transform(lot);
        Envelope bounds=shaped.getEnvelopeInternal();
        double rear=sign>0?yard.getMaxY():yard.getMinY();
        Envelope back=new Envelope(bounds);
        if(sign>0)back.init(bounds.getMinX(),bounds.getMaxX(),rear+.5,bounds.getMaxY());
        else back.init(bounds.getMinX(),bounds.getMaxX(),bounds.getMinY(),rear-.5);
        List<Envelope> openings=new ArrayList<>();
        if(sign>0?rear+.5<bounds.getMaxY():rear-.5>bounds.getMinY())openings.add(back);
        if(yard.getMinX()-.5>bounds.getMinX())
            openings.add(new Envelope(bounds.getMinX(),yard.getMinX()-.5,bounds.getMinY(),bounds.getMaxY()));
        if(yard.getMaxX()+.5<bounds.getMaxX())
            openings.add(new Envelope(yard.getMaxX()+.5,bounds.getMaxX(),bounds.getMinY(),bounds.getMaxY()));
        for(Envelope opening:openings){
            for(Polygon localMeadow:polygons(intersection(shaped,GF.toGeometry(opening)))){
                if(localMeadow.getArea()<lot.getArea()/2 || width(localMeadow)<23)continue;
                Geometry cut=world.transform(GF.toGeometry(opening));
                List<Polygon> patches=polygons(intersection(lot,cut));
                if(patches.size()!=1)continue;
                Polygon meadow=patches.get(0);
                Geometry yardPiece=difference(lot,cut);
                if(!(yardPiece instanceof Polygon) || !yardPiece.covers(site.yard)
                        || lot.getArea()<2*yardPiece.getArea())continue;
                return new Property(lot,(Polygon)yardPiece,meadow);
            }
        }
        return new Property(site.yard,site.yard,null);
    }

    private static void add(List<Candidate> result,long id,Kind kind,Geometry geometry,String reason){
        for(Polygon p:polygons(geometry)){
            String key=Long.toHexString(id)+"/"+result.size();
            result.add(new Candidate(key,id,kind.tags(),p,reason));
        }
    }
}
