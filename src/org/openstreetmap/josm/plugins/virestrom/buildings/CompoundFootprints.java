package org.openstreetmap.josm.plugins.virestrom.buildings;

import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.geom.util.AffineTransformation;

/** Seeded connected section growth. Union/difference never salvage the largest component. */
final class CompoundFootprints {
    static final class Section {
        Geometry netRegion; double connectorLength; Vec2 frameCenter;
        final Polygon polygon; final int parent, generation; final double angle, width, depth, shared;
        Section(Polygon p, int parent, int generation, double angle, double w, double d, double shared) {
            polygon=p; frameCenter=new Vec2(p.getCentroid().getX(),p.getCentroid().getY()); this.parent=parent; this.generation=generation; this.angle=angle; width=w; depth=d; this.shared=shared;
        }
    }
    private static final class Feature {
        final String prefix;final double width,depth,angle,secondAngle;
        Feature(String p,double w,double d,double a) {this(p,w,d,a,a+Math.PI/2);}
        Feature(String p,double w,double d,double a,double b) {prefix=p;width=w;depth=d;angle=a;secondAngle=b;}
    }
    static final class Result {
        BuildingPolygon polygon; List<Section> sections; int additions, angled; boolean fallback;
    }
    static LinkedHashMap<String,Double> table(String text, String[] allowed, boolean counts) {
        LinkedHashMap<String,Double> out = new LinkedHashMap<>();
        try {
            for (String entry : text.trim().split("[,; ]+")) {
                String[] pair = entry.split(":", -1);
                if (pair.length != 2) throw new IllegalArgumentException();
                double weight=Double.parseDouble(pair[1]);
                if (!Double.isFinite(weight) || weight < 0) throw new IllegalArgumentException();
                if (allowed != null && !Arrays.asList(allowed).contains(pair[0])) throw new IllegalArgumentException();
                if (allowed == null) {
                    double n=Double.parseDouble(pair[0]);
                    if (!Double.isFinite(n) || (counts && (n < 0 || n > 32 || n != Math.rint(n)))) throw new IllegalArgumentException();
                }
                out.put(pair[0], weight);
            }
            if (!Double.isFinite(out.values().stream().mapToDouble(Double::doubleValue).sum()) || out.values().stream().mapToDouble(Double::doubleValue).sum() <= 0) throw new IllegalArgumentException();
        } catch (RuntimeException ex) { throw new IllegalArgumentException("Invalid weighted table '" + text + "'. Use value:weight pairs" + (counts ? "; counts must be 0–32" : "")); }
        return out;
    }
    private static String pick(String text, Random r) {
        Map<String,Double> t=table(text,nullSafe(text),false);
        double n=r.nextDouble()*t.values().stream().mapToDouble(Double::doubleValue).sum();
        for (Map.Entry<String,Double> e:t.entrySet()) if ((n-=e.getValue())<=0) return e.getKey();
        return t.keySet().iterator().next();
    }
    private static String[] nullSafe(String s) {
        if (s.matches(".*[a-zA-Z].*")) return s.replaceAll(":[^,; ]+", "").split("[,; ]+");
        return null;
    }
    private static double sample(Random r, double a, double b) { return a+r.nextDouble()*(b-a); }
    private static double range(HouseStyle s, String key, Random r) { return sample(r,s.num(key+"Min"),s.num(key+"Max")); }
    private static boolean chance(HouseStyle s, String key, Random r) { return r.nextDouble()*100<s.num(key); }
    private static Polygon rectangle(double w,double d,Vec2 center,double angle) {
        List<Vec2> p=Footprints.rect(-w/2,-d/2,w/2,d/2);
        List<Vec2> q=new ArrayList<>(); for(Vec2 v:p) q.add(center.add(v.rotate(angle)));
        return BuildingPolygon.polygon(q);
    }
    /** A wing root follows the parent wall instead of exposing the back corners of a rotated box. */
    static Polygon flushWing(double width,double depth,Vec2 attachment,double parentAngle,double angle,double embed) {
        double cos=Math.cos(angle-parentAngle);if(cos<0.2)return null;
        return flushWing(width,depth,attachment,parentAngle,angle,embed,width/cos);
    }
    private static Polygon flushWing(double width,double depth,Vec2 attachment,double parentAngle,double angle,double embed,double sharedRoot) {
        double delta=angle-parentAngle,cos=Math.cos(delta);if(cos<0.2)return null;
        Vec2 farLeft=new Vec2(-width/2,depth).rotate(delta),farRight=new Vec2(width/2,depth).rotate(delta);
        if(Math.min(farLeft.y,farRight.y)<=embed)return null;
        List<Vec2> external=Arrays.asList(new Vec2(-width/(2*cos),0),new Vec2(width/(2*cos),0),farRight,farLeft);
        // External geometry starts exactly at the parent wall. Only this tongue enters the parent,
        // so a wider or rotated wing cannot expose tiny back-corner triangles beyond the parent edge.
        Polygon head=BuildingPolygon.polygon(external);
        Polygon tongue=BuildingPolygon.polygon(Footprints.rect(-sharedRoot/2,-embed,sharedRoot/2,embed));
        Geometry joined=head.union(tongue);
        if(!(joined instanceof Polygon)||!joined.isValid())return null;
        joined=AffineTransformation.rotationInstance(parentAngle).transform(joined);
        return (Polygon)AffineTransformation.translationInstance(attachment.x,attachment.y).transform(joined);
    }

    private static boolean solid(Geometry g) { return g instanceof Polygon && !g.isEmpty() && g.isValid() && ((Polygon)g).getNumInteriorRing()==0; }

    static Result create(HouseStyle s, HouseStyle.Form form, double target, List<Vec2> base, boolean attached,
                         List<Vec2> envelope, Random r, Plan report, boolean simple, boolean courtyard, java.util.function.BooleanSupplier cancelled, boolean rowCorner) {
        try {
            double ratio=sample(r,form.ratioMin,form.ratioMax);
            String family=simple?"rectangle":pick(rowCorner&&!s.str("row.cornerFamilies").trim().isEmpty()?s.str("row.cornerFamilies"):s.str("body.families"),r);
            if(family.equals("courtyard") && !courtyard) return reject(report,"courtyard family: building is not eligible or courtyard draw was off");
            int count=simple?0:(int)Double.parseDouble(pick(s.str("add.counts"),r));
            if (family.equals("rectangle") || family.equals("courtyard") || s.num("add.chance")==0) count=0;
            if (!simple && count>0) {
                if(family.equals("L")) count=Math.max(1,count);
                if(family.equals("T")||family.equals("U")) count=Math.max(2,count);
            }
            double share=count==0?1:range(s,"body.share",r)/100;
            Envelope be=BuildingPolygon.polygon(base).getEnvelopeInternal();
            double width=attached?be.getWidth():Math.sqrt(target*share/ratio), depth=target*share/width;
            if(!attached) {
                if(s.num("fp.maxWidth")>0) width=Math.min(width,s.num("fp.maxWidth"));
                depth=target*share/width;
                if(s.num("fp.maxDepth")>0 && depth>s.num("fp.maxDepth")) {depth=s.num("fp.maxDepth");width=target*share/depth;}
            }
            Polygon body=rectangle(width,depth,new Vec2(width/2,depth/2),0);
            Geometry shape=body;
            List<Section> sections=new ArrayList<>(); sections.add(new Section(body,-1,0,0,width,depth,0));
            int angled=0,requested=0;
            for(int i=0;i<count;i++) {
                if(cancelled.getAsBoolean()) return null;
                if(!chance(s,"add.chance",r)) continue;
                requested++;
                boolean added=false;
                for(int a=0;a<(int)s.num("search.additions");a++) {
                    int pi=chance(s,"add.earlier",r)?r.nextInt(sections.size()):0;
                    if((family.equals("L")&&i==0)||((family.equals("T")||family.equals("U"))&&i<2))pi=0;
                    Section parent=sections.get(pi);
                    if(parent.generation>=s.num("add.maxGeneration")) continue;
                    String side=attached?"rear":pick(s.str("add.sides"),r);
                    double edgeAngle=side.equals("front")?Math.PI:side.equals("rear")?0:(r.nextBoolean()?Math.PI/2:-Math.PI/2);
                    if (pi==0 && ((family.equals("U") && i<2)||(family.equals("L") && i==0))) edgeAngle=0;
                    if (pi==0 && family.equals("T") && i<2) edgeAngle=i==0?Math.PI/2:-Math.PI/2;
                    double deflection=0;
                    if(chance(s,"angle.chance",r)) {
                        switch(s.str("angle.mode")) {
                            case "Continuous": deflection=sample(r,s.num("angle.min"),s.num("angle.max")); break;
                            case "Weighted": deflection=Double.parseDouble(pick(s.str("angle.weights"),r)); break;
                            case "Context": deflection=-Math.toDegrees(parent.angle); break;
                            default: break;
                        }
                    }
                    double angle=parent.angle+edgeAngle+Math.toRadians(deflection);
                    double ar=range(s,"add.ratio",r), area=target*range(s,"add.share",r)/100;
                    double w=Math.max(s.num("add.widthMin"),Math.sqrt(area/ar));
                    if(pi==0 && family.equals("U") && i<2) w=Math.min(w,parent.width*0.4);
                    if(pi==0 && family.equals("L") && i==0) w=Math.min(w,parent.width*0.65);
                    if(w<s.num("add.widthMin"))continue;
                    double d=Math.max(s.num("add.depthMin"),area/w);
                    if(s.num("add.widthMax")>0) w=Math.min(w,s.num("add.widthMax"));
                    if(s.num("add.depthMax")>0) d=Math.min(d,s.num("add.depthMax"));
                    if (d/w<s.num("add.ratioMin") || d/w>s.num("add.ratioMax")) continue;
                    boolean sideEdge=Math.abs(Math.sin(edgeAngle))>0.5;
                    double edgeLen=sideEdge?parent.depth:parent.width;
                    double along=sample(r,s.num("add.positionMin"),s.num("add.positionMax"))/100;
                    if(chance(s,"add.corner",r)) along=r.nextBoolean()?0:1;
                    if(family.equals("U")&&i<2&&pi==0) along=i==0?0:1;
                    if(family.equals("L")&&i==0&&pi==0) along=r.nextBoolean()?0:1;
                    if(family.equals("T")&&i<2&&pi==0) along=i==0?1:0;
                    double overlap=Math.max(s.num("add.sharedMin"),s.num("add.connectorMin"))*1.25;
                    if(w<overlap || edgeLen<overlap) continue;
                    double offset=(along-0.5)*Math.max(0,edgeLen-w);
                    double pa=parent.angle+edgeAngle;
                    Vec2 pc=parent.frameCenter;
                    Vec2 attach=pc.add(new Vec2(offset,(sideEdge?parent.width:parent.depth)/2).rotate(pa));
                    boolean connector=chance(s,"connector.chance",r);
                    double linkLength=connector?range(s,"connector.length",r):0;
                    double embed=Math.min(0.3,(sideEdge?parent.width:parent.depth)*0.15);
                    Polygon wing;
                    Geometry addition;
                    double cos=Math.cos(angle-pa);if(cos<0.2)continue;
                    double rootSpan=Math.min((connector?overlap:w)/cos,edgeLen);
                    double clamped=Math.max(-edgeLen/2+rootSpan/2,Math.min(edgeLen/2-rootSpan/2,offset));
                    attach=pc.add(new Vec2(clamped,(sideEdge?parent.width:parent.depth)/2).rotate(pa));
                    if(connector) {
                        Vec2 center=attach.add(new Vec2(0,d/2-overlap*0.45+linkLength).rotate(angle));
                        wing=rectangle(w,d,center,angle);
                        Polygon link=flushWing(overlap,linkLength+overlap,attach,pa,angle,embed,rootSpan);
                        if(link==null)continue;
                        addition=wing.union(link);
                    } else {
                        wing=flushWing(w,d,attach,pa,angle,embed,rootSpan);
                        if(wing==null)continue;
                        addition=wing;
                    }
                    if(attached && (wing.getEnvelopeInternal().getMinX()<0 || wing.getEnvelopeInternal().getMaxX()>width)) continue;
                    Geometry intersection=addition.intersection(parent.polygon);
                    if(intersection.getArea()<Math.min(w,overlap)*embed*0.25) continue;
                    // Require a substantial continuous shared span, measured through the overlap envelope.
                    if(intersection.getEnvelopeInternal().getDiameter()<overlap) continue;
                    Geometry union=shape.union(addition);
                    double net=union.getArea()-shape.getArea();
                    if(!solid(union)||net<target*s.num("add.shareMin")/100 || net>target*s.num("add.shareMax")/100+1e-6) continue;
                    Section child=new Section(wing,pi,parent.generation+1,angle,w,d,connector?overlap:Math.min(w,edgeLen)*0.8);
                    if(!connector)child.frameCenter=attach.add(new Vec2(0,d/2).rotate(angle));
                    child.connectorLength=linkLength;child.netRegion=addition.difference(shape);shape=union;sections.add(child);
                    if(Math.abs(deflection)>1e-5) angled++;
                    added=true; break;
                }
                if(!added) report.reason("addition: attachment, size or topology constraints exhausted");
            }
            if(requested>0 && sections.size()==1) return reject(report,"growth: all requested additions failed; retrying layout");
            if(solid(shape)) {
                Polygon cleaned=JoinCleanup.clean((Polygon)shape,s.num("valid.featureMin"),s.num("valid.cleanupBudget"));
                if(!cleaned.equalsExact(shape))report.reason("join cleanup: removed small accidental seam geometry");
                shape=cleaned;
            }
            List<Feature> features=new ArrayList<>();
            if(!simple) {
                shape=details(shape,s,"recess",target,attached,r,report,features);
                shape=details(shape,s,"detail",target,attached,r,report,features);
                if(!attached && chance(s,"chamfer.chance",r)) shape=chamfers(shape,s,r,features);
            }
            int holes=0;
            if(courtyard && !simple) {
                for(int i=0;i<(int)s.num("court.count");i++) {
                    boolean made=false;
                    for(int a=0;a<(int)s.num("search.additions");a++) {
                        Envelope e=shape.getEnvelopeInternal();
                        double w=range(s,"court.size",r),d=range(s,"court.size",r);
                        Polygon hole=rectangle(w,d,new Vec2(sample(r,e.getMinX(),e.getMaxX()),sample(r,e.getMinY(),e.getMaxY())),0);
                        if(!shape.contains(hole.buffer(s.num("court.thickness")))) continue;
                        Geometry diff=shape.difference(hole);
                        if(diff instanceof Polygon && diff.isValid()) { shape=diff;holes++;made=true;break; }
                    }
                    if(!made) report.reason("courtyard: insufficient surrounding thickness");
                }
            }
            double sx=attached?1:Math.sqrt(target/shape.getArea()), sy=attached?target/shape.getArea():sx;
            double fittedTx=0,fittedTy=0;
            if(attached) {
                // Solve area against the actual lot sides, keeping every shared wall on its original line.
                // This also handles trapezoidal lots without independently rescaling finished units.
                Polygon env=BuildingPolygon.polygon(envelope);
                if(env.getArea()<target-1e-6) return reject(report,"area: attached buildable lot is smaller than target");
                Envelope original=shape.getEnvelopeInternal();
                double tx=be.getMinX()-original.getMinX(),ty=be.getMinY()-original.getMinY();
                fittedTx=tx;fittedTy=ty;
                double low=0,high=Math.max(1,sy);
                Geometry fitted=shape;
                for(int i=0;i<16;i++) {
                    fitted=AffineTransformation.translationInstance(tx,ty).transform(AffineTransformation.scaleInstance(1,high).transform(shape)).intersection(env);
                    if(fitted.getArea()>=target) break;
                    high*=2;
                }
                if(fitted.getArea()<target-1e-6) return reject(report,"area: attached row cannot reach target within lot");
                for(int i=0;i<48;i++) {
                    sy=(low+high)/2;
                    fitted=AffineTransformation.translationInstance(tx,ty).transform(AffineTransformation.scaleInstance(1,sy).transform(shape)).intersection(env);
                    if(fitted.getArea()<target) low=sy;else high=sy;
                }
                shape=fitted;
            } else shape=AffineTransformation.scaleInstance(sx,sy).transform(shape);
            double eps=s.num("valid.epsilon");
            AffineTransformation scale=AffineTransformation.scaleInstance(sx,sy);
            AffineTransformation shift=AffineTransformation.translationInstance(fittedTx,fittedTy);
            if(sections.size()>1) {
                double bodyShare=shift.transform(scale.transform(body)).intersection(shape).getArea()/target*100;
                if(bodyShare<s.num("body.shareMin")-1e-6 || bodyShare>s.num("body.shareMax")+1e-6) return reject(report,"area: final main body share outside configured range");
                for(Section sec:sections) if(sec.netRegion!=null) {
                    double shareAdded=shift.transform(scale.transform(sec.netRegion)).intersection(shape).getArea()/target*100;
                    if(shareAdded<s.num("add.shareMin")-1e-6 || shareAdded>s.num("add.shareMax")+1e-6) return reject(report,"area: final net addition share outside configured range");
                }
            }
            for(Feature feature:features) {
                double widthScale=Math.hypot(sx*Math.cos(feature.angle),sy*Math.sin(feature.angle));
                double depthScale=Math.hypot(sx*Math.cos(feature.secondAngle),sy*Math.sin(feature.secondAngle));
                if(feature.prefix.equals("chamfer")) {
                    if(Math.min(feature.width*widthScale,feature.depth*depthScale)<s.num("chamfer.min")-eps || Math.max(feature.width*widthScale,feature.depth*depthScale)>s.num("chamfer.max")+eps)
                        return reject(report,"dimensions: chamfer outside final size clamps");
                    continue;
                }
                if(feature.width*widthScale<s.num(feature.prefix+".widthMin")-eps || feature.width*widthScale>s.num(feature.prefix+".widthMax")+eps
                    ||feature.depth*depthScale<s.num(feature.prefix+".depthMin")-eps ||feature.depth*depthScale>s.num(feature.prefix+".depthMax")+eps)
                    return reject(report,"dimensions: final "+feature.prefix+" size outside configured clamps");
            }
            for(Section sec:sections) {
                if(sec.parent<0) continue;
                double minScale=Math.min(sx,sy);
                double widthScale=Math.hypot(sx*Math.cos(sec.angle),sy*Math.sin(sec.angle));
                double depthScale=Math.hypot(sx*Math.sin(sec.angle),sy*Math.cos(sec.angle));
                if(sec.width*widthScale<Math.max(s.num("valid.wingMin"),s.num("add.widthMin"))-eps
                    ||sec.depth*depthScale<s.num("add.depthMin")-eps || sec.shared*minScale<Math.max(s.num("add.sharedMin"),s.num("add.connectorMin"))-eps)
                    return reject(report,"dimensions: wing or connection too small after area normalization");
                if(s.num("add.widthMax")>0 && sec.width*widthScale>s.num("add.widthMax")+eps) return reject(report,"dimensions: final wing width exceeds maximum");
                if(s.num("add.depthMax")>0 && sec.depth*depthScale>s.num("add.depthMax")+eps) return reject(report,"dimensions: final wing depth exceeds maximum");
                if(sec.connectorLength>0 && (sec.connectorLength*depthScale<s.num("connector.lengthMin")-eps || sec.connectorLength*depthScale>s.num("connector.lengthMax")+eps))
                    return reject(report,"dimensions: final connector length outside configured range");
                double aspect=sec.depth*depthScale/(sec.width*widthScale);
                if(aspect<s.num("add.ratioMin")-eps || aspect>s.num("add.ratioMax")+eps) return reject(report,"dimensions: final wing aspect ratio outside range");
            }
            if(sections.size()>1) {
                Geometry core=shape.buffer(-Math.max(s.num("add.connectorMin"),s.num("add.sharedMin"))/2+eps);
                if(core.isEmpty() || core.getNumGeometries()!=1) return reject(report,"topology: connection pinches below minimum width");
            }
            if(!attached && chance(s,"angle.reflect",r)) shape=AffineTransformation.scaleInstance(-1,1).transform(shape);
            if(!attached && !s.str("orientation.mode").equals("Frontage")) {
                double orientation=s.str("orientation.mode").equals("Weighted")?Double.parseDouble(pick(s.str("orientation.weights"),r)):sample(r,s.num("orientation.min"),s.num("orientation.max"));
                shape=AffineTransformation.rotationInstance(Math.toRadians(orientation)).transform(shape);
            }
            if(!attached && s.num("rot.jitter")>0) shape=AffineTransformation.rotationInstance(Math.toRadians(sample(r,-s.num("rot.jitter"),s.num("rot.jitter")))).transform(shape);
            Envelope e=shape.getEnvelopeInternal();
            if((s.num("fp.maxWidth")>0 && e.getWidth()>s.num("fp.maxWidth")+eps)
                ||(s.num("fp.maxDepth")>0 && e.getHeight()>s.num("fp.maxDepth")+eps)) return reject(report,"dimensions: final envelope exceeds width/depth cap");
            double tx=(be.getMinX()+be.getMaxX()-e.getMinX()-e.getMaxX())/2;
            double ty=be.getMinY()-e.getMinY();
            if(!attached) shape=AffineTransformation.translationInstance(tx,ty).transform(shape);
            BuildingPolygon p=BuildingPolygon.from(shape);
            if(!walls(p,s)) return reject(report,"topology: short wall or acute corner");
            Polygon env=BuildingPolygon.polygon(envelope);
            if(!env.covers(shape) && !attached) {
                Envelope bounds=env.getEnvelopeInternal(),boundsShape=shape.getEnvelopeInternal();
                double x=sample(r,bounds.getMinX(),Math.max(bounds.getMinX(),bounds.getMaxX()-boundsShape.getWidth()));
                double y=sample(r,bounds.getMinY(),Math.max(bounds.getMinY(),bounds.getMaxY()-boundsShape.getHeight()));
                shape=AffineTransformation.translationInstance(x-boundsShape.getMinX(),y-boundsShape.getMinY()).transform(shape);
                p=BuildingPolygon.from(shape);
            }
            if(!env.covers(shape) && !env.buffer(1e-7).covers(shape)) return reject(report,"fit: complete footprint exceeds setback envelope");
            // Verify deliberate holes after normalization, including distance to other holes.
            Polygon outer=BuildingPolygon.polygon(p.outer);
            for(int i=0;i<p.holes.size();i++) {
                Polygon h=BuildingPolygon.polygon(p.holes.get(i));
                if(h.getBoundary().distance(outer.getBoundary())<s.num("court.thickness")-eps) return reject(report,"courtyard: thickness after scaling");
                List<Vec2> ring=p.holes.get(i);
                for(int j=0;j<ring.size();j++) {
                    double length=ring.get(j).dist(ring.get((j+1)%ring.size()));
                    if(length<s.num("court.sizeMin")-eps || length>s.num("court.sizeMax")+eps) return reject(report,"courtyard: hole size after scaling");
                }
                for(int j=0;j<i;j++) if(h.distance(BuildingPolygon.polygon(p.holes.get(j)))<s.num("court.thickness")-eps) return reject(report,"courtyard: holes too close");
            }
            Result result=new Result();result.polygon=p;result.sections=sections;result.additions=sections.size()-1;result.angled=angled;result.fallback=simple;return result;
        } catch (org.locationtech.jts.geom.TopologyException | IllegalArgumentException ex) {
            return reject(report,"topology: " + ex.getMessage());
        }
    }
    private static Result reject(Plan report,String reason) { report.reason(reason);return null; }
    private static Geometry details(Geometry shape,HouseStyle s,String prefix,double area,boolean attached,Random r,Plan report,List<Feature> features) {
        if(!chance(s,prefix+".chance",r)||(s.str(prefix+".counts").trim().isEmpty() && s.num(prefix+".count")==0)) return shape;
        int count=s.str(prefix+".counts").trim().isEmpty()?1+r.nextInt((int)s.num(prefix+".count")):(int)Double.parseDouble(pick(s.str(prefix+".counts"),r));
        for(int i=0;i<count;i++) {
            boolean applied=false;
            for(int a=0;a<(int)s.num("search.additions");a++) {
            List<Vec2> points=BuildingPolygon.points(((Polygon)shape).getExteriorRing());
            if(Geom.signedArea(points)<0) Collections.reverse(points);
            int edge=r.nextInt(points.size());Vec2 p=points.get(edge),q=points.get((edge+1)%points.size()),dir=q.sub(p).norm();
            String side=dir.x>0.7?"front":dir.x< -0.7?"rear":"side";
            if(attached && !side.equals("rear")) continue;
            if(!Arrays.asList(s.str(prefix+".sides").split("[,; ]+")).contains(side)) continue;
            double w=range(s,prefix+".width",r),d=range(s,prefix+".depth",r);
            if(prefix.equals("detail") && s.str("detail.scale").equals("Proportional")) {
                double v=Math.sqrt(area)*s.num("detail.proportion")/100;
                w=Math.max(s.num("detail.widthMin"),Math.min(s.num("detail.widthMax"),v));
                d=Math.max(s.num("detail.depthMin"),Math.min(s.num("detail.depthMax"),v));
            }
            // Candidate dimensions determine clearance; the configured maximum never disqualifies an edge.
            double margin=Math.max(Math.max(s.num("valid.wallMin"),s.num("valid.featureMin")),d);
            if(p.dist(q)<w+2*margin || w<=0 || d<=0) continue;
            double start=sample(r,margin,p.dist(q)-margin-w);
            if(prefix.equals("recess")) start=margin+(p.dist(q)-2*margin-w)*sample(r,s.num("recess.positionMin"),s.num("recess.positionMax"))/100;
            boolean outward=prefix.equals("detail")&&chance(s,"detail.outward",r);
            Vec2 origin=p.add(dir.mul(start)),normal=dir.left();
            double overlap=Math.min(0.05,d/4);
            List<Vec2> cut=Arrays.asList(origin.sub(normal.mul(overlap)),origin.add(dir.mul(w)).sub(normal.mul(overlap)),
                origin.add(dir.mul(w)).add(normal.mul(d)),origin.add(normal.mul(d)));
            if(outward) cut=Arrays.asList(origin.add(normal.mul(overlap)),origin.add(dir.mul(w)).add(normal.mul(overlap)),origin.add(dir.mul(w)).sub(normal.mul(d)),origin.sub(normal.mul(d)));
            Geometry candidate=outward?shape.union(BuildingPolygon.polygon(cut)):shape.difference(BuildingPolygon.polygon(cut));
            if(solid(candidate)&&candidate.getArea()>area*0.1) {shape=candidate;features.add(new Feature(prefix,w,d,Math.atan2(dir.y,dir.x)));applied=true;break;}
            report.reason(prefix+": rejected disconnected detail");
            }
            if(!applied)report.reason(prefix+": sampled dimensions or corner clearance could not fit");
        }
        return shape;
    }
    private static Geometry chamfers(Geometry shape,HouseStyle s,Random r,List<Feature> features) {
        for(int k=0;k<(int)s.num("chamfer.count");k++) {
            List<Vec2> p=BuildingPolygon.points(((Polygon)shape).getExteriorRing());
            int i=r.nextInt(p.size());Vec2 b=p.get(i),a=p.get((i+p.size()-1)%p.size()),c=p.get((i+1)%p.size());
            Vec2 ba=a.sub(b).norm(),bc=c.sub(b).norm();
            double angle=Math.toDegrees(Math.acos(Math.max(-1,Math.min(1,ba.dot(bc)))));
            if(angle<s.num("chamfer.angleMin")||angle>s.num("chamfer.angleMax")) continue;
            double size=sample(r,s.num("chamfer.min"),s.num("chamfer.max"));
            double face=sample(r,s.num("chamfer.faceMin"),s.num("chamfer.faceMax"));
            if(angle+face>=179)continue;
            double second=size*Math.sin(Math.toRadians(face))/Math.sin(Math.toRadians(angle+face));
            if(second<s.num("chamfer.min") || second>s.num("chamfer.max") || size>=b.dist(a)*0.4 || second>=b.dist(c)*0.4) continue;
            Geometry diff=shape.difference(BuildingPolygon.polygon(Arrays.asList(b,b.add(ba.mul(size)),b.add(bc.mul(second)))));
            if(solid(diff)) {shape=diff;features.add(new Feature("chamfer",size,second,Math.atan2(ba.y,ba.x),Math.atan2(bc.y,bc.x)));}
        }
        return shape;
    }
    private static boolean walls(BuildingPolygon p,HouseStyle s) {
        List<List<Vec2>> rings=new ArrayList<>(p.holes);rings.add(p.outer);
        for(List<Vec2> ring:rings) for(int i=0;i<ring.size();i++) {
            Vec2 a=ring.get((i+ring.size()-1)%ring.size()),b=ring.get(i),c=ring.get((i+1)%ring.size());
            if(b.dist(c)<s.num("valid.wallMin")) return false;
            double cos=a.sub(b).norm().dot(c.sub(b).norm());
            if(Math.toDegrees(Math.acos(Math.max(-1,Math.min(1,cos))))<s.num("valid.cornerMin")) return false;
        }
        return p.outer.size()<=2048;
    }
}
