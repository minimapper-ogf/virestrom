package org.openstreetmap.josm.plugins.virestrom.rural;
import java.util.*;
/** Compact, metric calculation settings; display conversion belongs to the dialog. */
public final class RuralSettings {
    public enum Kind {
        MEADOW("landuse", "meadow", "Meadow"), CROP("landuse", "farmland", "Farmland"),
        ORCHARD("landuse", "orchard", "Orchard"), WOOD("natural", "wood", "Wood"),
        SCREE("natural", "scree", "Scree"), RESIDENTIAL("landuse", "residential", "Residential");

        private final String key, value, label;
        Kind(String key, String value, String label) { this.key=key; this.value=value; this.label=label; }
        public Map<String,String> tags(){return Collections.singletonMap(key,value);}
        @Override public String toString(){return label;}
    }
    public enum Layout {
        CONTINUOUS("Continuous Fill"), PATCHWORK("Avone-premerge"),
        GROUPED("Avone"), INDIANA("Mishota"),
        PASSAMAQUEETS("Passamaqueets");
        boolean grouped(){return this==GROUPED || this==PASSAMAQUEETS;}
        private final String label;
        Layout(String label) { this.label=label; }
        @Override public String toString(){return label;}
    }
    public static final double DEFAULT_FIELD_AREA=10_000;
    public static final double DEFAULT_GROUP_AREA=60_000;
    static final List<Kind> LEGACY_KINDS=List.of(Kind.WOOD,Kind.ORCHARD,Kind.MEADOW,Kind.SCREE);
    static final Map<Kind,Integer> LEGACY_WEIGHTS=Map.of(Kind.WOOD,30,Kind.ORCHARD,45,Kind.MEADOW,25,Kind.SCREE,0);
    public final Kind output;
    public final Layout layout;
    public final double roadInset, radius, clearance, minArea, fieldArea, groupArea;
    public final Map<Map<String,String>,Integer> weights;
    public final boolean rounding;
    private static final int DEFAULT_FARM_HOMES=25;
    public enum IndianaParameter {
        FARM("Target farm lot", 80*IndianaParcels.ACRE, 20000, 4000000),
        HOME("Typical residential lot", 3*IndianaParcels.ACRE, 1000, 120000),
        GROVE("Typical woodlot side", 120, 20, 450),
        ROADSIDE("Roadside chance", 56, 0, 100),
        RIVER("River / canal bank", 140, 0, 300),
        STREAM("Stream bank", 35, 0, 300),
        DRAIN("Drain / ditch bank", 12, 0, 300),
        VARIATION("Bank width variation", 65, 0, 100),
        SHOULDERS("Wooded shoulder chance", 43, 0, 100);

        final String label;
        final double initial,min,max;
        IndianaParameter(String label,double initial,double min,double max){
            this.label=label;this.initial=initial;this.min=min;this.max=max;
        }
        boolean area(){return this==FARM || this==HOME;}
        boolean percent(){return this==VARIATION || this==SHOULDERS || this==ROADSIDE;}
    }
    public static final class IndianaOptions {
        private final Map<IndianaParameter,Double> tuning;
        public final boolean separateFields;
        public double value(IndianaParameter key){return tuning.getOrDefault(key,key.initial);}
        public final int yardScale, woodedBanks, woodlots, dividers, farmHomes;
        public IndianaOptions(int yardScale,int woodedBanks,int woodlots,int dividers){
            this(yardScale,woodedBanks,woodlots,dividers,DEFAULT_FARM_HOMES);
        }
        public IndianaOptions(int yardScale,int woodedBanks,int woodlots,int dividers,int farmHomes){
            this(yardScale,woodedBanks,woodlots,dividers,farmHomes,Map.of(),false);
        }
        public IndianaOptions(int yardScale,int woodedBanks,int woodlots,int dividers,int farmHomes,
                              Map<IndianaParameter,Double> tuning,boolean separateFields){
            tuning.forEach((key,value)->{
                if(!Double.isFinite(value) || value<key.min || value>key.max)
                    throw new IllegalArgumentException(key.label+" is out of range.");
            });
            this.tuning=Map.copyOf(tuning);
            this.separateFields=separateFields;
            if(yardScale<25 || yardScale>200 || woodedBanks<0 || woodedBanks>100 || woodlots<0 || woodlots>100 || dividers<0 || dividers>100 || farmHomes<0 || farmHomes>100)
                throw new IllegalArgumentException("Indiana layout settings are out of range.");
            this.yardScale=yardScale;this.woodedBanks=woodedBanks;this.woodlots=woodlots;this.dividers=dividers;this.farmHomes=farmHomes;
        }
    }
    public static final IndianaOptions DEFAULT_INDIANA=new IndianaOptions(100,65,35,45);
    public static final class PassamaqueetsOptions {
        public final int straightness, angle, treeRows;
        public final double minOpening, maxOpening;
        public PassamaqueetsOptions(int straightness,int angle,int treeRows,double minOpening,double maxOpening){
            if(straightness<0 || straightness>100 || angle<0 || angle>45 || treeRows<0 || treeRows>100)
                throw new IllegalArgumentException("Passamaqueets field controls are out of range.");
            if(!Double.isFinite(minOpening+maxOpening) || minOpening<0 || maxOpening<minOpening)
                throw new IllegalArgumentException("Opening sizes must be nonnegative and the minimum cannot exceed the maximum.");
            this.straightness=straightness;this.angle=angle;this.treeRows=treeRows;
            this.minOpening=minOpening;this.maxOpening=maxOpening;
        }
    }
    public static final PassamaqueetsOptions DEFAULT_PASS=new PassamaqueetsOptions(30,16,15,1500,5500);
    public final PassamaqueetsOptions pass;
    public final IndianaOptions indiana;
    public RuralSettings(Kind output,double roadInset,boolean rounding,double radius,double clearance,double minArea){
        this(output,roadInset,rounding,radius,clearance,minArea,Layout.CONTINUOUS,DEFAULT_FIELD_AREA);
    }
    public RuralSettings(Kind output,double roadInset,boolean rounding,double radius,double clearance,double minArea,
                         Layout layout,double fieldArea){
        this(output,roadInset,rounding,radius,clearance,minArea,layout,fieldArea,DEFAULT_GROUP_AREA,Map.of());
    }
    public RuralSettings(Kind output,double roadInset,boolean rounding,double radius,double clearance,double minArea,
                         Layout layout,double fieldArea,double groupArea,Map<Map<String,String>,Integer> weights){
        this(output,roadInset,rounding,radius,clearance,minArea,layout,fieldArea,groupArea,weights,DEFAULT_INDIANA);
    }
    public RuralSettings(Kind output,double roadInset,boolean rounding,double radius,double clearance,double minArea,
                         Layout layout,double fieldArea,double groupArea,Map<Map<String,String>,Integer> weights,IndianaOptions indiana){
        this(output,roadInset,rounding,radius,clearance,minArea,layout,fieldArea,groupArea,weights,indiana,DEFAULT_PASS);
    }
    public RuralSettings(Kind output,double roadInset,boolean rounding,double radius,double clearance,double minArea,
                         Layout layout,double fieldArea,double groupArea,Map<Map<String,String>,Integer> weights,
                         IndianaOptions indiana,PassamaqueetsOptions pass){
        this.pass=Objects.requireNonNull(pass);
        if(output==null || !Double.isFinite(roadInset+radius+clearance+minArea) || Math.min(Math.min(roadInset,radius),Math.min(clearance,minArea))<0)
            throw new IllegalArgumentException("Distances and minimum area must be finite and nonnegative.");
        if(layout==null || !Double.isFinite(fieldArea) || fieldArea<=0)
            throw new IllegalArgumentException("Typical plot area must be finite and positive.");
        if(!Double.isFinite(groupArea) || groupArea<=0)
            throw new IllegalArgumentException("Typical group area must be finite and positive.");
        this.output=output;this.roadInset=roadInset;this.rounding=rounding;this.radius=radius;this.clearance=clearance;this.minArea=minArea;
        this.layout=layout;this.fieldArea=fieldArea;this.groupArea=groupArea;
        this.indiana=Objects.requireNonNull(indiana);
        Map<Map<String,String>,Integer> groupWeights=new LinkedHashMap<>();
        weights.forEach((tags, weight)->{
            if(tags.isEmpty() || weight<0 || tags.containsKey("type"))
                throw new IllegalArgumentException("Each group needs area tags and a nonnegative weight.");
            groupWeights.merge(Collections.unmodifiableMap(new TreeMap<>(tags)),weight,Integer::sum);
        });
        this.weights=Collections.unmodifiableMap(groupWeights);
    }
    static Map<String,String> parseCoverTags(String text){
        Map<String,String> tags=new TreeMap<>();
        for(String token:text.split(";",-1)){
            String pair=token.trim();
            if(pair.isEmpty())continue;
            int index=pair.indexOf('=');
            String key=index<0?"":pair.substring(0,index).trim();
            String value=index<0?"":pair.substring(index+1).trim();
            if(key.isEmpty() || key.chars().anyMatch(Character::isWhitespace) || value.isEmpty())
                throw new IllegalArgumentException("Enter tags as key=value pairs separated by semicolons.");
            if(key.equals("type"))throw new IllegalArgumentException("JOSM sets the type tag for multipolygons.");
            if(tags.putIfAbsent(key,value)!=null)throw new IllegalArgumentException("Duplicate tag key "+key+".");
        }
        if(tags.isEmpty())throw new IllegalArgumentException("Enter at least one key=value tag.");
        return tags;
    }
    static String tagText(Map<String,String> tags){
        StringJoiner text=new StringJoiner("; ");
        tags.forEach((key,value)->text.add(key+"="+value));
        return text.toString();
    }
    public boolean patchwork(RuralInput.Mode mode){return mode==RuralInput.Mode.AREA && (layout==Layout.PATCHWORK || layout.grouped());}
    public boolean grouped(RuralInput.Mode mode){return mode==RuralInput.Mode.AREA && layout.grouped();}
    public boolean indiana(RuralInput.Mode mode){return mode==RuralInput.Mode.AREA && layout==Layout.INDIANA;}
    public boolean partitioned(RuralInput.Mode mode){return patchwork(mode) || indiana(mode);}
    public static RuralSettings defaults(){return new RuralSettings(Kind.MEADOW,6,true,5,.5,100);}
}
