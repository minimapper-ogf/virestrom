package org.openstreetmap.josm.plugins.virestrom.tagging;

import java.util.*;
import org.openstreetmap.josm.spi.preferences.Config;

/** Explicit weighted choices: zero weights never occur; no hidden fallback distribution. */
public final class TagSettings {
    public enum Use { HOUSE, APARTMENTS, BUSINESS, BASIC;
        @Override public String toString(){return this==HOUSE?"Residents per building":this==APARTMENTS?"Residents per apartment":this==BUSINESS?"Business / employees":"Basic building";}
    }
    public enum DensityUnit { METRIC, IMPERIAL;
        public double squareMetres(){return this==METRIC?100:92.90304;}
        @Override public String toString(){return this==METRIC?"per 100 m² of floor area":"per 1,000 ft² of floor area";}
    }
    public static final class Distribution {
        public final double[] values,weights;
        public Distribution(double[] values,double[] weights){
            if(values.length==0 || values.length!=weights.length)throw new IllegalArgumentException("Add at least one weighted value.");
            this.values=values.clone();this.weights=weights.clone();double total=0;Set<Double> seen=new HashSet<>();
            for(int i=0;i<values.length;i++){
                if(!Double.isFinite(values[i]) || values[i]<0 || values[i]>1000000 || !seen.add(values[i]))throw new IllegalArgumentException("Values must be unique, finite numbers between 0 and 1,000,000.");
                if(!Double.isFinite(weights[i]) || weights[i]<0 || weights[i]>10)throw new IllegalArgumentException("Each weight must be between 0 and 10.");
                total+=weights[i];
            }
            if(total<=0)throw new IllegalArgumentException("Give at least one value a positive weight.");
        }
        public double total(){double n=0;for(double w:weights)n+=w;return n;}
        public double mean(){double n=0;for(int i=0;i<values.length;i++)n+=values[i]*weights[i];return n/total();}
        public double sample(Random random){double n=random.nextDouble()*total();for(int i=0;i<values.length;i++){n-=weights[i];if(weights[i]>0 && n<0)return values[i];}for(int i=weights.length-1;i>=0;i--)if(weights[i]>0)return values[i];throw new AssertionError();}
        public void integers(String label,int max){for(double v:values)if(v!=Math.rint(v)||v>max)throw new IllegalArgumentException(label+" must use whole numbers from 0 to "+max+".");}
        public String encode(){List<String> parts=new ArrayList<>();for(int i=0;i<values.length;i++)parts.add(values[i]+":"+weights[i]);return String.join(",",parts);}
        public static Distribution parse(String text){String[] parts=text.split(",");double[] v=new double[parts.length],w=new double[parts.length];try{for(int i=0;i<parts.length;i++){String[] pair=parts[i].split(":");if(pair.length!=2)throw new NumberFormatException();v[i]=Double.parseDouble(pair[0]);w[i]=Double.parseDouble(pair[1]);}return new Distribution(v,w);}catch(NumberFormatException ex){throw new IllegalArgumentException("Invalid saved weighted choices.");}}
        public static Distribution counts(double... weights){double[] values=new double[weights.length];for(int i=0;i<values.length;i++)values[i]=i;return new Distribution(values,weights);}
    }
    public static final class Profile {
        public String type;public Use use;public double weight;
        public Distribution levels=Distribution.counts(0,5,4,1,0,0,0,0,0,0,0);
        public Distribution residents=Distribution.counts(1,3,6,4,2,1,0,0,0,0,0);
        public Distribution employees=new Distribution(new double[]{0,1,2,5,10,20,50},new double[]{0,1,3,5,3,1,0});
        public double unitArea=75,floorHeight=3;
        public boolean estimateEmployees,existingEmployeesOnly=true;
        public DensityUnit densityUnit=DensityUnit.METRIC;
        public String addedTags="";
        public Profile(String type,Use use,double weight){this.type=type;this.use=use;this.weight=weight;floorHeight=use==Use.APARTMENTS?3.2:use==Use.BUSINESS?4:3;}
        @Override public String toString(){return type;}
        public void validate(){
            if(type==null || !type.matches("[a-z][a-z0-9_:-]*"))throw new IllegalArgumentException("Building types must be tag values such as house, apartments, office or warehouse.");
            if(use==null || densityUnit==null || !Double.isFinite(weight) || weight<0 || weight>10)throw new IllegalArgumentException(type+": type weight must be between 0 and 10.");
            levels.integers("Levels",1000);residents.integers("Residents",1000000);
            if(!Double.isFinite(unitArea)||unitArea<=0 || !Double.isFinite(floorHeight)||floorHeight<=0)throw new IllegalArgumentException(type+": unit size and floor height must be positive numbers.");
            parseTags(addedTags);
        }
    }
    public final List<Profile> profiles=new ArrayList<>();
    public final Map<String,String> address=new LinkedHashMap<>();
    public String addedTags="",firstNumber="";
    public long increment=1;
    public void validate(){
        double total=0;Set<String> names=new HashSet<>();for(Profile p:profiles){p.validate();if(!names.add(p.type))throw new IllegalArgumentException("Use each building type only once: "+p.type);total+=p.weight;}
        if(total<=0)throw new IllegalArgumentException("Give at least one building type a positive weight.");
        parseTags(addedTags);
        if(!firstNumber.isEmpty())try{Long.parseLong(firstNumber);}catch(NumberFormatException ex){if(increment!=0)throw new IllegalArgumentException("Use a whole starting house number, or set increment to zero for a number such as 12A.");}
    }
    public Profile sample(Random random){double total=0;for(Profile p:profiles)total+=p.weight;double n=random.nextDouble()*total;for(Profile p:profiles){n-=p.weight;if(p.weight>0 && n<0)return p;}for(int i=profiles.size()-1;i>=0;i--)if(profiles.get(i).weight>0)return profiles.get(i);throw new IllegalStateException("No enabled building types.");}
    public static Map<String,String> parseTags(String text){
        Map<String,String> tags=new LinkedHashMap<>();Set<String> managed=new HashSet<>(Arrays.asList("building","building:levels","building:residents","building:units","height","type"));
        for(String line:text.split("\\R")){if(line.trim().isEmpty())continue;int at=line.indexOf('=');if(at<=0 || line.substring(at+1).trim().isEmpty())throw new IllegalArgumentException("Added tags need one key=value per line, with a nonempty value.");
            String key=line.substring(0,at).trim(),value=line.substring(at+1).trim();if(key.matches(".*\\s.*") || managed.contains(key))throw new IllegalArgumentException("Set "+key+" through the profile controls, rather than Added tags.");
            if(tags.put(key,value)!=null)throw new IllegalArgumentException("Duplicate added tag: "+key);
        }return tags;
    }
    public static TagSettings defaults(){TagSettings s=new TagSettings();
        s.profiles.add(new Profile("house",Use.HOUSE,10));s.profiles.add(new Profile("apartments",Use.APARTMENTS,0));
        for(String t:Arrays.asList("detached","semidetached_house","terrace","bungalow","residential"))s.profiles.add(new Profile(t,Use.HOUSE,0));
        for(String t:Arrays.asList("commercial","retail","office","industrial","warehouse","hotel"))s.profiles.add(new Profile(t,Use.BUSINESS,0));
        for(String t:Arrays.asList("garage","shed","school","hospital","civic"))s.profiles.add(new Profile(t,Use.BASIC,0));return s;
    }
    private static final String KEY="virestrom.tagger.v2.";
    public void save(){validate();Properties props=new Properties();props.setProperty("count",Integer.toString(profiles.size()));
        for(int i=0;i<profiles.size();i++){Profile p=profiles.get(i);String k=i+".";
            props.setProperty(k+"type",p.type);props.setProperty(k+"use",p.use.name());props.setProperty(k+"weight",Double.toString(p.weight));
            props.setProperty(k+"levels",p.levels.encode());props.setProperty(k+"residents",p.residents.encode());props.setProperty(k+"employees",p.employees.encode());
            props.setProperty(k+"unitArea",Double.toString(p.unitArea));props.setProperty(k+"floorHeight",Double.toString(p.floorHeight));props.setProperty(k+"added",p.addedTags);
            props.setProperty(k+"estimate",Boolean.toString(p.estimateEmployees));props.setProperty(k+"existing",Boolean.toString(p.existingEmployeesOnly));props.setProperty(k+"density",p.densityUnit.name());
        }
        props.setProperty("added",addedTags);props.setProperty("first",firstNumber);props.setProperty("increment",Long.toString(increment));
        for(Map.Entry<String,String> e:address.entrySet())props.setProperty("address."+e.getKey(),e.getValue());
        try{java.io.StringWriter writer=new java.io.StringWriter();props.store(writer,null);Config.getPref().put(KEY+"settings",writer.toString());}catch(java.io.IOException ex){throw new IllegalStateException(ex);}
    }
    public static TagSettings load(){String stored=Config.getPref().get(KEY+"settings","");if(stored.isEmpty()){TagSettings s=defaults();s.address.put("addr:country",Config.getPref().get("virestrom.country",""));s.address.put("addr:state",Config.getPref().get("virestrom.state",""));return s;}
        try{Properties props=new Properties();props.load(new java.io.StringReader(stored));TagSettings s=new TagSettings();int count=Integer.parseInt(props.getProperty("count"));if(count<1||count>100)throw new IllegalArgumentException();
            for(int i=0;i<count;i++){String k=i+".";Profile p=new Profile(props.getProperty(k+"type"),Use.valueOf(props.getProperty(k+"use")),Double.parseDouble(props.getProperty(k+"weight")));
                p.levels=Distribution.parse(props.getProperty(k+"levels"));p.residents=Distribution.parse(props.getProperty(k+"residents"));p.employees=Distribution.parse(props.getProperty(k+"employees"));
                p.unitArea=Double.parseDouble(props.getProperty(k+"unitArea"));p.floorHeight=Double.parseDouble(props.getProperty(k+"floorHeight"));p.addedTags=props.getProperty(k+"added","");
                p.estimateEmployees=Boolean.parseBoolean(props.getProperty(k+"estimate"));p.existingEmployeesOnly=Boolean.parseBoolean(props.getProperty(k+"existing","true"));p.densityUnit=DensityUnit.valueOf(props.getProperty(k+"density","METRIC"));s.profiles.add(p);
            }
            s.addedTags=props.getProperty("added","");s.firstNumber=props.getProperty("first","");s.increment=Long.parseLong(props.getProperty("increment","1"));
            for(String key:props.stringPropertyNames())if(key.startsWith("address."))s.address.put(key.substring(8),props.getProperty(key));s.validate();return s;
        }catch(Exception ex){return defaults();}
    }
}
