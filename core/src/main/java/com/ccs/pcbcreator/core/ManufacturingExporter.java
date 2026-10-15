package com.ccs.pcbcreator.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Deterministic 2..32-layer RS-274X/X2 and decimal-metric Excellon writer.
 * The board is viewed from the top; all files use the same bottom-left origin.
 * Rotated/mirrored rectangular pads are regions; round/obround pads are
 * circular flashes/strokes, so arbitrary component rotations remain exact.
 * Fabrication is gated by DRC/ERC and unsupported copper is never discarded.
 */
public final class ManufacturingExporter {
    private static final double MASK_EXPANSION=.05;
    private ManufacturingExporter() { }

    public static Map<String,String> export(Project source) {return export(source, "");}
    /** Selected assembly affects placement/procurement only; all CAM remains physical. */
    public static Map<String,String> export(Project source,String variantId) {
        ProjectValidator.validate(source);
        Project p=source.copy();Connectivity.rebuild(p);
        ZoneFiller.FillResult fill=ZoneFiller.fill(p);List<Issue> issues=RulesChecker.check(p,fill);
        StringBuilder failures=new StringBuilder();int errors=0;
        for(Issue issue:issues)if(issue.isError()) {if(errors++<8)failures.append(issue.code).append(": ").append(issue.message).append('\n');}
        if(errors>0)throw new IllegalArgumentException("Fabrication blocked by "+errors+" error(s):\n"+failures);
        Map<String,String> files=new LinkedHashMap<>();
        if(!p.differentialPairs.isEmpty())files.put("differential-pairs.json",PairAnalysis.manifest(p));
        for(int layer:Layers.of(p).physicalOrder)files.put(copperFile(layer),copper(p,layer,false,fill));
        if(p.stackup!=null||!p.netClasses.isEmpty()){files.put("stackup.json",stackup(p));files.put("net-rules.json",netRules(p));}
        files.put("top-mask.gts",copper(p,0,true,fill));files.put("bottom-mask.gbs",copper(p,1,true,fill));
        files.put("top-silk.gto",silk(p,false));files.put("bottom-silk.gbo",silk(p,true));
        files.put("board-outline.gm1",outline(p));
        files.put("plated-drill.drl",drills(p,true));files.put("nonplated-drill.drl",drills(p,false));
        Map<String,String> assembly=AssemblyExporter.files(p,variantId);
        for(Map.Entry<String,String> entry:assembly.entrySet())if(!entry.getKey().equals("README.txt"))files.put(entry.getKey(),entry.getValue());
        files.put("netlist.json",netlist(p));
        files.put("schematic.svg",svg(p,true,fill));files.put("pcb.svg",svg(p,false,fill));
        files.put("DRC.txt",diagnostics(issues));files.put("README.txt",readme(p,issues)+"\n"+assembly.get("README.txt"));
        return Collections.unmodifiableMap(files);
    }

    private static String copper(Project p,int layer,boolean mask,ZoneFiller.FillResult fill) {
        List<CopperGeometry.Shape> shapes=new ArrayList<>();
        for(Component c:p.components)for(Pad pad:p.part(c.libraryId).pads)
            if(pad.drill>0||layer==(c.bottom?1:0))shapes.add(CopperGeometry.pad(c,pad,layer,mask?MASK_EXPANSION:0));
        for(Via via:p.vias){Point at=new Point(via.x,via.y);shapes.add(CopperGeometry.stroke(via.id,via.net,layer,at,at,via.diameter+(mask?MASK_EXPANSION*2:0)));}
        if(mask)for(Hole hole:p.holes){Point at=new Point(hole.x,hole.y);shapes.add(CopperGeometry.stroke(hole.id,"",layer,at,at,hole.diameter+MASK_EXPANSION*2));}
        if(!mask)for(Track track:p.tracks)if(track.layer==layer)
            for(int i=1;i<track.points.size();i++)shapes.add(CopperGeometry.stroke(track.id,track.net,layer,track.points.get(i-1),track.points.get(i),track.width));
        List<ZoneFiller.FilledZone> pours=new ArrayList<>();if(!mask)for(ZoneFiller.FilledZone zone:fill.zones)if(zone.layer==layer)pours.add(zone);
        return gerber(p,(mask?"Soldermask,":"Copper,L"+Layers.of(p).physicalOrdinal(layer)+",")+(layer==0?"Top":layer==1?"Bot":"Inr"),mask,shapes,pours);
    }
    public static String copperFile(int layer){return layer==0?"top-copper.gtl":layer==1?"bottom-copper.gbl":"inner-"+(layer-1)+"-copper.g"+(layer-1);}
    private static String stackup(Project p){LayerStack stack=p.stackup==null?LayerStack.nominal(2,1.6):p.stackup;List<Object> physical=new ArrayList<>();for(int i=0;i<stack.copper.size();i++){CopperLayer c=stack.copper.get(i);physical.add(ProjectCodec.map("kind","copper","id",c.id,"name",c.name,"canonical",Layers.nativeName(c.id),"thickness_mm",c.thickness));if(i<stack.dielectric.size()){DielectricLayer d=stack.dielectric.get(i);physical.add(ProjectCodec.map("kind",d.type.name(),"material",d.material,"thickness_mm",d.thickness,"relative_permittivity",d.epsilonR,"loss_tangent",d.lossTangent));}}return Json.write(ProjectCodec.map("format","pcbcreator-physical-stack","version",1,"nominal_material_data",true,"total_thickness_mm",Layers.of(p).thickness,"physical_order",physical));}
    private static String netRules(Project p){List<Object> classes=new ArrayList<>();classes.add(policyObject("Default",p.rules));for(NetClass c:p.netClasses)classes.add(policyObject(c.name,c.rules));Map<String,String> assignments=new TreeMap<>();for(Map.Entry<String,String> e:p.netClassAssignments.entrySet())for(NetClass c:p.netClasses)if(c.id.equals(e.getValue()))assignments.put(e.getKey(),c.name);return Json.write(ProjectCodec.map("format","pcbcreator-net-rules","version",1,"classes",classes,"assignments",assignments));}
    private static Map<String,Object> policyObject(String name,Rules r){return ProjectCodec.map("name",name,"clearance_mm",r.clearance,"minimum_track_mm",r.minTrack,"minimum_drill_mm",r.minDrill,"edge_clearance_mm",r.edgeClearance);}
    private static String silk(Project p,boolean bottom) {
        List<CopperGeometry.Shape> shapes=new ArrayList<>();
        for(Component component:p.components)if(component.bottom==bottom){Part part=p.part(component.libraryId);shapes.addAll(StrokeFont.strokes(component.id,component.reference,component.x,component.y-part.height/2-.6,1.2,bottom));}
        for(Label label:p.labels)if(label.layer==(bottom?3:2))shapes.addAll(StrokeFont.strokes(label.id,label.text,label.x,label.y,label.size,bottom));
        return gerber(p,"Legend,"+(bottom?"Bot":"Top"),false,shapes);
    }
    private static String outline(Project p) {
        List<CopperGeometry.Shape> shapes=new ArrayList<>();
        for(List<Point> ring:BoardGeometry.of(p).contours)
            for(int i=0;i<ring.size();i++)shapes.add(CopperGeometry.stroke("outline","",0,ring.get(i),ring.get((i+1)%ring.size()),.05));
        return gerber(p,"Profile,NP",false,shapes);
    }

    /** One definition per aperture; emit geometry only after the complete aperture table. */
    private static String gerber(Project p,String function,boolean negative,List<CopperGeometry.Shape> shapes) {
        return gerber(p,function,negative,shapes,Collections.emptyList());
    }
    private static String gerber(Project p,String function,boolean negative,List<CopperGeometry.Shape> shapes,List<ZoneFiller.FilledZone> pours) {
        Map<String,Integer> apertures=new LinkedHashMap<>();
        for(CopperGeometry.Shape shape:shapes)if(shape.polygon==null)apertures.computeIfAbsent(f(shape.radius*2),key->10+apertures.size());
        if(apertures.isEmpty())apertures.put("0.001000",10);
        StringBuilder out=new StringBuilder("G04 PCBCreator - ").append(comment(p.name)).append("*\n");
        out.append("%TF.GenerationSoftware,CyberCraft,PCBCreator,1.0*%\n%TF.Part,Single*%\n%TF.FileFunction,").append(function).append("*%\n");
        out.append("%TF.FilePolarity,").append(negative?"Negative":"Positive").append("*%\n%FSLAX46Y46*%\n%MOMM*%\n");
        for(Map.Entry<String,Integer> aperture:apertures.entrySet())out.append("%ADD").append(aperture.getValue()).append("C,").append(aperture.getKey()).append("*%\n");
        out.append("%LPD*%\nG01*\n");int selected=-1;
        if(!pours.isEmpty()) {
            int aperture=apertures.values().iterator().next();out.append('D').append(aperture).append("*\n");selected=aperture;
            // Plot pours and their clear voids first. Base pads/tracks/vias are
            // replotted below, so a foreign pad inside a void is never erased.
            for(ZoneFiller.FilledZone zone:pours)for(ZoneFiller.Polygon polygon:zone.polygons){out.append("%LPD*%\n");region(out,p,polygon.outer);for(List<Point> hole:polygon.holes){out.append("%LPC*%\n");region(out,p,hole);}out.append("%LPD*%\n");}
        }
        for(CopperGeometry.Shape shape:shapes) {
            int aperture=shape.polygon==null?apertures.get(f(shape.radius*2)):apertures.values().iterator().next();
            if(aperture!=selected){out.append('D').append(aperture).append("*\n");selected=aperture;}
            if(shape.polygon!=null) {
                out.append("G36*\n");xy(out,p,shape.polygon.get(0),"D02");
                for(int i=1;i<shape.polygon.size();i++)xy(out,p,shape.polygon.get(i),"D01");
                xy(out,p,shape.polygon.get(0),"D01");out.append("G37*\n");
            } else if(shape.a.distance(shape.b)<1e-9)xy(out,p,shape.a,"D03");
            else {xy(out,p,shape.a,"D02");xy(out,p,shape.b,"D01");}
        }
        return out.append("M02*\n").toString();
    }
    private static void region(StringBuilder out,Project p,List<Point> ring){out.append("G36*\n");xy(out,p,ring.get(0),"D02");for(int i=1;i<ring.size();i++)xy(out,p,ring.get(i),"D01");xy(out,p,ring.get(0),"D01");out.append("G37*\n");}
    private static void xy(StringBuilder out,Project p,Point point,String command) {
        out.append('X').append(Math.round(point.x*1_000_000)).append('Y').append(Math.round((p.boardHeight-point.y)*1_000_000)).append(command).append("*\n");
    }
    private static String comment(String raw){return raw==null?"":raw.replaceAll("[^ -~]","?").replace('*','_').replace('%','_');}
    private static String f(double value){return String.format(Locale.ROOT,"%.6f",Math.abs(value)<.0000005?0:value);}

    private static final class DrillHit {
        final Point point;final double diameter;
        DrillHit(Point point,double diameter){this.point=point;this.diameter=diameter;}
    }
    private static String drills(Project p,boolean plated) {
        List<DrillHit> holes=new ArrayList<>();
        if(plated) {
            for(Component c:p.components)for(Pad pad:p.part(c.libraryId).pads)if(pad.drill>0)holes.add(new DrillHit(Geometry.padPosition(c,pad),pad.drill));
            for(Via via:p.vias)holes.add(new DrillHit(new Point(via.x,via.y),via.drill));
        } else for(Hole hole:p.holes)holes.add(new DrillHit(new Point(hole.x,hole.y),hole.diameter));
        Map<String,Integer> tools=new TreeMap<>();for(DrillHit hole:holes)tools.put(f(hole.diameter),0);
        int number=1;for(String key:tools.keySet())tools.put(key,number++);
        StringBuilder out=new StringBuilder("M48\n;PCBCreator ").append(plated?"PTH":"NPTH").append(" - explicit decimal millimetres\n;Same bottom-left origin as all Gerber layers\nMETRIC,LZ\n");
        out.append(plated?";TYPE=PLATED\n":";TYPE=NON_PLATED\n");
        for(Map.Entry<String,Integer> tool:tools.entrySet())out.append(tool(tool.getValue())).append('C').append(tool.getKey()).append('\n');
        out.append("G90\n%\nG05\n");Set<String> written=new TreeSet<>();
        for(Map.Entry<String,Integer> entry:tools.entrySet()) {
            out.append(tool(entry.getValue())).append('\n');
            for(DrillHit hole:holes)if(f(hole.diameter).equals(entry.getKey())) {
                String coordinate="X"+f(hole.point.x)+"Y"+f(p.boardHeight-hole.point.y);
                if(written.add(entry.getKey()+coordinate))out.append(coordinate).append('\n');
            }
        }
        return out.append("M30\n").toString();
    }
    private static String tool(int value){return String.format(Locale.ROOT,"T%02d",value);}

    public static String bom(Project project) {return AssemblyExporter.bom(project, "");}


    private static String netlist(Project p) {
        StringBuilder out=new StringBuilder("{\"format\":\"pcbcreator-netlist\",\"version\":1,\"name\":").append(json(p.name)).append(",\"components\":[");
        for(int i=0;i<p.components.size();i++) {
            if(i>0)out.append(',');Component c=p.components.get(i);
            out.append("{\"reference\":").append(json(c.reference)).append(",\"value\":").append(json(c.value)).append(",\"footprint\":").append(json(c.libraryId)).append(",\"pins\":{");
            int n=0;for(Pin pin:p.part(c.libraryId).pins){if(n++>0)out.append(',');out.append(json(pin.number)).append(':').append(json(c.pinNets.getOrDefault(pin.number,"")));}
            out.append("}}");
        }
        return out.append("]}\n").toString();
    }
    private static String json(String value) {
        StringBuilder out=new StringBuilder("\"");String text=value==null?"":value;
        for(int i=0;i<text.length();i++){char c=text.charAt(i);switch(c){case '\\':out.append("\\\\");break;case '"':out.append("\\\"");break;case '\n':out.append("\\n");break;case '\r':out.append("\\r");break;case '\t':out.append("\\t");break;default:if(c<32)out.append(String.format(Locale.ROOT,"\\u%04x",(int)c));else out.append(c);}}
        return out.append('"').toString();
    }

    public static String svg(Project source,boolean schematic) {
        ProjectValidator.validate(source);
        Project p=source.copy();Connectivity.rebuild(p);
        return schematic?schematicDocument(p):svg(p,false,ZoneFiller.fill(p));
    }
    private static String svg(Project p,boolean schematic,ZoneFiller.FillResult fill) {
        if(schematic)return schematicDocument(p);
        double minX=0,minY=0,maxX=p.boardWidth,maxY=p.boardHeight;
        if(schematic&&!p.components.isEmpty()) {
            minX=Double.POSITIVE_INFINITY;minY=Double.POSITIVE_INFINITY;maxX=Double.NEGATIVE_INFINITY;maxY=Double.NEGATIVE_INFINITY;
            for(Component c:p.components){minX=Math.min(minX,c.sx-20);minY=Math.min(minY,c.sy-24);maxX=Math.max(maxX,c.sx+20);maxY=Math.max(maxY,c.sy+24);}
            for(Wire w:p.wires)for(Point at:w.points){minX=Math.min(minX,at.x-4);minY=Math.min(minY,at.y-4);maxX=Math.max(maxX,at.x+4);maxY=Math.max(maxY,at.y+4);}
        }
        StringBuilder out=new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"").append(f(minX-4)).append(' ').append(f(minY-4)).append(' ').append(f(maxX-minX+8)).append(' ').append(f(maxY-minY+8)).append("\" width=\"").append(f(maxX-minX+8)).append("mm\" height=\"").append(f(maxY-minY+8)).append("mm\">\n<title>").append(xml(p.name)).append(schematic?" — schematic":" — PCB top view").append("</title>\n");
        boardSvg(out,p,fill);
        return out.append("</svg>\n").toString();
    }
    private static void boardSvg(StringBuilder out,Project p,ZoneFiller.FillResult fill) {
        out.append("<path data-board-material=\"true\" d=\"");for(List<Point> ring:BoardGeometry.of(p).contours)svgRing(out,ring);out.append("\" fill=\"#183d35\" fill-rule=\"evenodd\" stroke=\"#b6d7c9\" stroke-width=\".12\"/>\n");
        for(Zone zone:p.zones)if(!zone.points.isEmpty())out.append("<polygon points=\"").append(points(zone.points)).append("\" fill=\"none\" stroke=\"#dbbd51\" stroke-width=\".15\" stroke-dasharray=\".8 .5\"><title>Zone source outline ").append(xml(zone.net)).append("</title></polygon>\n");
        List<Integer> order=new ArrayList<>(Layers.of(p).physicalOrder);Collections.reverse(order);for(int layer:order) {
            out.append("<g data-copper-layer-id=\"").append(layer).append("\" data-copper-name=\"").append(Layers.nativeName(layer)).append("\">\n");
            if(fill.valid())for(ZoneFiller.FilledZone zone:fill.zones)if(zone.layer==layer)for(ZoneFiller.Polygon polygon:zone.polygons){out.append("<path data-zone-id=\"").append(xml(zone.id)).append("\" d=\"");svgRing(out,polygon.outer);for(List<Point> hole:polygon.holes)svgRing(out,hole);out.append("\" fill=\"").append(layer==0?"#bd6851":"#4877ae").append("\" fill-rule=\"evenodd\"><title>").append(xml(zone.net)).append(" verified copper pour</title></path>\n");}
            for(Track t:p.tracks)if(t.layer==layer)out.append("<polyline points=\"").append(points(t.points)).append("\" fill=\"none\" stroke=\"").append(layer==0?"#f58c68":"#77aaff").append("\" stroke-width=\"").append(f(t.width)).append("\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><title>").append(xml(t.net)).append("</title></polyline>\n");
            for(Component c:p.components)for(Pad pad:p.part(c.libraryId).pads)if(pad.drill>0||layer==(c.bottom?1:0))svgShape(out,CopperGeometry.pad(c,pad,layer,0),pad.drill>0?"#e8c769":layer==0?"#f58c68":"#77aaff");
            for(Via via:p.vias){Point at=new Point(via.x,via.y);svgShape(out,CopperGeometry.stroke(via.id,via.net,layer,at,at,via.diameter),"#e8c769");}out.append("</g>\n");
        }
        for(Component c:p.components) {
            Part part=p.part(c.libraryId);Point center=new Point(c.x,c.y);
            List<Point> corners=new ArrayList<>();corners.add(CopperGeometry.local(c,center,-part.width/2,-part.height/2));corners.add(CopperGeometry.local(c,center,part.width/2,-part.height/2));corners.add(CopperGeometry.local(c,center,part.width/2,part.height/2));corners.add(CopperGeometry.local(c,center,-part.width/2,part.height/2));
            out.append("<polygon points=\"").append(points(corners)).append("\" fill=\"none\" stroke=\"#e2ecda\" stroke-width=\".12\"><title>").append(xml(c.reference+" "+c.value)).append("</title></polygon>\n");
            boardText(out,c.reference,c.x,c.y-part.height/2-.6,1.2,"#f4f1dc",c.bottom);
            for(Pad pad:part.pads)if(pad.drill>0)holeSvg(out,Geometry.padPosition(c,pad),pad.drill);
        }
        for(Via via:p.vias){Point at=new Point(via.x,via.y);holeSvg(out,at,via.drill);}
        for(Label label:p.labels)boardText(out,label.text,label.x,label.y,label.size,label.layer==2?"#f4f1dc":"#a4bbe6",label.layer==3);
        if(fill.valid())for(Connection connection:Connectivity.ratsnest(p,fill))out.append("<path d=\"M").append(f(connection.from.x)).append(' ').append(f(connection.from.y)).append(" L").append(f(connection.to.x)).append(' ').append(f(connection.to.y)).append("\" stroke=\"#d2da75\" stroke-width=\".12\" stroke-dasharray=\".7 .5\" fill=\"none\"/>\n");
        for(Hole hole:p.holes)out.append("<circle data-hole-id=\"").append(xml(hole.id)).append("\" cx=\"").append(f(hole.x)).append("\" cy=\"").append(f(hole.y)).append("\" r=\"").append(f(hole.diameter/2)).append("\" fill=\"#101b22\"><title>NPTH ").append(f(hole.diameter)).append(" mm</title></circle>\n");
    }
    private static void svgRing(StringBuilder out,List<Point> ring){out.append('M').append(f(ring.get(0).x)).append(' ').append(f(ring.get(0).y));for(int i=1;i<ring.size();i++)out.append('L').append(f(ring.get(i).x)).append(' ').append(f(ring.get(i).y));out.append('Z');}
    /** Sheet-separated vector overview keeps identical page coordinates spatially independent. */
    private static String schematicDocument(Project p) {
        SchematicTopology.Index topology = new SchematicTopology.Index(p);
        List<String> sheets = new ArrayList<>(); sheets.add(""); for (SchematicSheet sheet : p.sheets) sheets.add(sheet.id);
        Map<String,double[]> bounds = new LinkedHashMap<>(); double width=0,height=0;
        for(String sheet:sheets){double[] box=schematicBounds(p,sheet,topology);bounds.put(sheet,box);width=Math.max(width,box[2]-box[0]+8);height+=box[3]-box[1]+24;}
        StringBuilder out=new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ").append(f(width)).append(' ').append(f(height)).append("\" width=\"").append(f(width)).append("mm\" height=\"").append(f(height)).append("mm\">\n<title>").append(xml(p.name)).append(" — schematic pages</title>\n");
        double y=0;
        for(String sheet:sheets){double[] box=bounds.get(sheet);double pageHeight=box[3]-box[1]+24;
            out.append("<g data-sheet-id=\"").append(xml(sheet)).append("\" transform=\"translate(").append(f(4-box[0])).append(' ').append(f(y+16-box[1])).append(")\">\n");
            out.append("<rect x=\"").append(f(box[0]-3)).append("\" y=\"").append(f(box[1]-15)).append("\" width=\"").append(f(width-2)).append("\" height=\"").append(f(pageHeight-2)).append("\" fill=\"#ffffff\" stroke=\"#536779\" stroke-width=\".2\"/>\n");
            text(out,sheetPath(p,sheet),box[0],box[1]-10,2.4,"#18334b");schematicSvg(out,p,sheet,topology);out.append("</g>\n");y+=pageHeight;
            if(out.length()>16*1024*1024)throw new IllegalArgumentException("Schematic SVG exceeds 16 MiB text budget");
        }
        return out.append("</svg>\n").toString();
    }
    private static String sheetPath(Project p,String id){if(id.isEmpty())return p.name+" / Root";Map<String,SchematicSheet> sheets=new HashMap<>();for(SchematicSheet s:p.sheets)sheets.put(s.id,s);List<String> names=new ArrayList<>();while(!id.isEmpty()){SchematicSheet s=sheets.get(id);names.add(s.name);id=s.parentId;}Collections.reverse(names);return p.name+" / "+String.join(" / ",names);}
    private static void include(double[] box,Point point,double margin){box[0]=Math.min(box[0],point.x-margin);box[1]=Math.min(box[1],point.y-margin);box[2]=Math.max(box[2],point.x+margin);box[3]=Math.max(box[3],point.y+margin);}
    private static double[] schematicBounds(Project p,String sheet,SchematicTopology.Index topology){
        double[] box={Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY};
        for(Component c:p.components)if(c.sheetId.equals(sheet)){Part part=p.part(c.libraryId);include(box,new Point(c.sx,c.sy),Math.max(20,Math.hypot(part.width,part.height)/2+4));for(Pin pin:part.pins)include(box,Geometry.pinPosition(c,pin),4);}
        for(Wire wire:p.wires)if(wire.sheetId.equals(sheet))for(Point point:topology.points(wire))include(box,point,4);
        for(SchematicBus bus:p.buses)if(bus.sheetId.equals(sheet)){for(Point at:bus.points)include(box,at,4);Point first=bus.points.get(0);include(box,new Point(first.x+bus.name.length(),first.y-3),4);}
        for(Junction junction:p.junctions)if(junction.sheetId.equals(sheet))include(box,new Point(junction.x,junction.y),4);
        for(NetPort port:p.ports)if(port.sheetId.equals(sheet)){Point at=topology.position(SchematicTopology.terminal(port));include(box,at,4);include(box,new Point(at.x+port.name.length()*1.0,at.y-2),4);}
        for(HierarchicalPort port:p.hierarchicalPorts){SchematicTopology.Endpoint endpoint=port.parentSheetId.equals(sheet)?SchematicTopology.parent(port):port.childSheetId.equals(sheet)?SchematicTopology.child(port):null;if(endpoint!=null){Point at=topology.position(endpoint);include(box,at,4);include(box,new Point(at.x+port.name.length()*1.0,at.y-2),4);}}
        return Double.isFinite(box[0])?box:new double[]{0,0,100,80};
    }
    private static void schematicSvg(StringBuilder out,Project p,String sheet,SchematicTopology.Index topology) {
        busSvg(out,p,sheet,topology);
        for(Wire w:p.wires)if(w.sheetId.equals(sheet))out.append("<polyline data-wire-id=\"").append(xml(w.id)).append("\" points=\"").append(points(topology.points(w))).append("\" fill=\"none\" stroke=\"#14804a\" stroke-width=\".3\"><title>").append(xml(w.net)).append("</title></polyline>\n");
        for(Component c:p.components)if(c.sheetId.equals(sheet)) {
            Part part=p.part(c.libraryId);double height=6;for(Pin pin:part.pins)height=Math.max(height,Math.abs(pin.y)*2+3);
            out.append("<g data-component-id=\"").append(xml(c.id)).append("\" transform=\"translate(").append(f(c.sx)).append(' ').append(f(c.sy)).append(") rotate(").append(f(c.schematicRotation)).append(")\">\n");
            out.append("<rect x=\"-4\" y=\"").append(f(-height/2)).append("\" width=\"8\" height=\"").append(f(height)).append("\" fill=\"#fff9dc\" stroke=\"#29435b\" stroke-width=\".3\"/>\n");
            for(Pin pin:part.pins){double bx=Math.max(-4,Math.min(4,pin.x)),by=Math.max(-height/2,Math.min(height/2,pin.y));out.append("<path d=\"M").append(f(pin.x)).append(' ').append(f(pin.y)).append(" L").append(f(bx)).append(' ').append(f(by)).append("\" fill=\"none\" stroke=\"#29435b\" stroke-width=\".2\"/>\n");out.append("<circle cx=\"").append(f(pin.x)).append("\" cy=\"").append(f(pin.y)).append("\" r=\".4\" fill=\"#fff\" stroke=\"#14804a\" stroke-width=\".15\"/>\n");text(out,pin.number,pin.x<0?pin.x+.6:pin.x-2,pin.y-.6,.9,"#657789");}
            text(out,c.reference,-4,-height/2-1,1.5,"#18334b");text(out,c.value,-4,height/2+2,1.2,"#536779");out.append("</g>\n");
        }
        for(Junction junction:p.junctions)if(junction.sheetId.equals(sheet))out.append("<circle data-junction-id=\"").append(xml(junction.id)).append("\" cx=\"").append(f(junction.x)).append("\" cy=\"").append(f(junction.y)).append("\" r=\".65\" fill=\"#14804a\"><title>").append(xml(junction.net)).append("</title></circle>\n");
        for(NetPort port:p.ports)if(port.sheetId.equals(sheet)){Point at=topology.position(SchematicTopology.terminal(port));out.append("<g data-port-id=\"").append(xml(port.id)).append("\" data-scope=\"").append(port.scope).append("\"><circle cx=\"").append(f(at.x)).append("\" cy=\"").append(f(at.y)).append("\" r=\".45\" fill=\"#7b3e91\"/>\n");text(out,port.name,at.x+1,at.y-1,1.4,"#7b3e91");out.append("</g>\n");}
        for(HierarchicalPort port:p.hierarchicalPorts){SchematicTopology.Endpoint terminal=port.parentSheetId.equals(sheet)?SchematicTopology.parent(port):port.childSheetId.equals(sheet)?SchematicTopology.child(port):null;if(terminal!=null){Point at=topology.position(terminal);out.append("<g data-hierarchical-port-id=\"").append(xml(port.id)).append("\"><path d=\"M").append(f(at.x)).append(' ').append(f(at.y)).append(" l1.2 -1.2 l1.2 1.2 l-1.2 1.2 Z\" fill=\"#b36728\"/>\n");text(out,port.name+" ["+port.direction+"]",at.x+3,at.y-1,1.4,"#b36728");out.append("</g>\n");}}
    }
    /** Bus strokes and typed taps are drawings, with explicit scalar names shown at their terminals. */
    private static void busSvg(StringBuilder out,Project p,String sheet,SchematicTopology.Index topology) {
        BusTopology.Index buses=new BusTopology.Index(p);
        for(SchematicBus bus:p.buses)if(bus.sheetId.equals(sheet)){out.append("<polyline data-bus-id=\"").append(xml(bus.id)).append("\" points=\"").append(points(bus.points)).append("\" fill=\"none\" stroke=\"#315baf\" stroke-width=\".65\"><title>").append(xml(bus.name)).append(" [").append(bus.members.size()).append("]</title></polyline>\n");Point at=bus.points.get(0);text(out,bus.name+" ["+bus.members.size()+"]",at.x,at.y-3,1.5,"#315baf");}
        for(BusTap tap:p.busTaps){SchematicBus bus=buses.buses.get(tap.busId);if(!bus.sheetId.equals(sheet))continue;BusMember member=buses.member(tap.busId,tap.memberId);Point at=topology.position(BusTopology.terminal(tap));out.append("<g data-bus-tap-id=\"").append(xml(tap.id)).append("\" data-member-id=\"").append(xml(member.id)).append("\"><path d=\"M").append(f(tap.x)).append(' ').append(f(tap.y)).append(" L").append(f(at.x)).append(' ').append(f(at.y)).append("\" fill=\"none\" stroke=\"#315baf\" stroke-width=\".2\" stroke-dasharray=\"1 1\"/>");text(out,member.name+" ["+member.scope+"]",at.x+1,at.y-2,1.2,"#315baf");out.append("</g>\n");}
        for(BusBinding binding:p.busBindings){SchematicBus parent=buses.buses.get(binding.parentBusId),child=buses.buses.get(binding.childBusId);SchematicBus bus=parent.sheetId.equals(sheet)?parent:child.sheetId.equals(sheet)?child:null;if(bus!=null){Point at=bus.points.get(bus.points.size()-1);text(out,binding.name+" ["+binding.direction+", "+binding.pairs.size()+" members]",at.x+2,at.y+2,1.2,"#b36728");}}
    }
    private static void svgShape(StringBuilder out,CopperGeometry.Shape shape,String color) {
        if(shape.polygon!=null)out.append("<polygon points=\"").append(points(shape.polygon)).append("\" fill=\"").append(color).append("\"/>\n");
        else if(shape.a.distance(shape.b)<1e-9)out.append("<circle cx=\"").append(f(shape.a.x)).append("\" cy=\"").append(f(shape.a.y)).append("\" r=\"").append(f(shape.radius)).append("\" fill=\"").append(color).append("\"/>\n");
        else out.append("<path d=\"M").append(f(shape.a.x)).append(' ').append(f(shape.a.y)).append(" L").append(f(shape.b.x)).append(' ').append(f(shape.b.y)).append("\" stroke=\"").append(color).append("\" stroke-width=\"").append(f(shape.radius*2)).append("\" stroke-linecap=\"round\"/>\n");
    }
    private static void holeSvg(StringBuilder out,Point point,double diameter){out.append("<circle cx=\"").append(f(point.x)).append("\" cy=\"").append(f(point.y)).append("\" r=\"").append(f(diameter/2)).append("\" fill=\"#101b22\"/>\n");}
    private static String points(List<Point> points){StringBuilder out=new StringBuilder();for(Point p:points){if(out.length()>0)out.append(' ');out.append(f(p.x)).append(',').append(f(p.y));}return out.toString();}
    private static void text(StringBuilder out,String text,double x,double y,double size,String color){out.append("<text x=\"").append(f(x)).append("\" y=\"").append(f(y)).append("\" font-family=\"sans-serif\" font-size=\"").append(f(size)).append("\" fill=\"").append(color).append("\">").append(xml(text)).append("</text>\n");}
    private static void boardText(StringBuilder out,String text,double x,double y,double size,String color,boolean bottom) {
        if(StrokeFont.supports(text))for(CopperGeometry.Shape stroke:StrokeFont.strokes("preview",text,x,y,size,bottom))svgShape(out,stroke,color);
        else if(bottom){out.append("<g transform=\"translate(").append(f(x)).append(' ').append(f(y)).append(") scale(-1 1)\">\n");text(out,text,0,0,size,color);out.append("</g>\n");}
        else text(out,text,x,y,size,color);
    }
    private static String xml(String text){return (text==null?"":text).replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;");}

    /** Passive SPICE template; unsupported active devices are rejected explicitly. */
    public static String spice(Project source) {
        Project p=source.copy();Connectivity.rebuild(p);Map<String,String> nets=new TreeMap<>();
        for(Component c:p.components)for(String net:c.pinNets.values())if(!nets.containsKey(net))nets.put(net,"GND".equalsIgnoreCase(net)||"0".equals(net)?"0":"n"+(nets.size()+1));
        StringBuilder out=new StringBuilder("* PCBCreator passive netlist: ").append(comment(p.name)).append('\n');
        for(Map.Entry<String,String> net:nets.entrySet())out.append("* ").append(net.getValue()).append(" = ").append(comment(net.getKey())).append('\n');
        int index=1;
        for(Component c:p.components) {
            if(!c.fitted)continue;
            Part part=p.part(c.libraryId);String prefix=c.libraryId.startsWith("resistor_")?"R":c.libraryId.startsWith("capacitor_")?"C":null;
            if(prefix==null) {if("Connector".equals(part.category)){out.append("* External connector ").append(comment(c.reference)).append('\n');continue;}throw new IllegalArgumentException("No validated SPICE model for "+c.reference+" ("+c.libraryId+").");}
            String a=c.pinNets.get("1"),b=c.pinNets.get("2");if(a==null||b==null)throw new IllegalArgumentException("SPICE requires both pins connected: "+c.reference);
            if(!c.value.matches("(?i)[+]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:e[+-]?[0-9]+)?(?:meg|[fpnumkgt])?"))throw new IllegalArgumentException("Unsupported SPICE numeric value: "+c.value);
            out.append(prefix).append(index++).append(' ').append(nets.get(a)).append(' ').append(nets.get(b)).append(' ').append(c.value).append(" * ").append(comment(c.reference)).append('\n');
        }
        return out.append("* Add explicit voltage/current sources and analysis directives before simulation.\n.end\n").toString();
    }
    private static String diagnostics(List<Issue> issues){StringBuilder out=new StringBuilder();if(issues.isEmpty())out.append("No issues in the supported rule set.\n");for(Issue issue:issues)out.append(issue).append('\n');return out.toString();}
    private static String readme(Project p,List<Issue> issues) {
        int warnings=0;for(Issue issue:issues)if("WARNING".equals(issue.severity))warnings++;
        return "PCBCreator fabrication package\nProject: "+p.name+"\nCoordinate field: "+f(p.boardWidth)+" x "+f(p.boardHeight)+" mm, "+p.copperLayers+" copper layers, "+f(Layers.of(p).thickness)+" mm nominal thickness; finished material follows every Profile contour, including "+p.cutouts.size()+" unplated milled cutout(s)\n\n"
                +"Gerber uses RS-274X/X2, millimetres, absolute 4.6 coordinates. All layers and drills share a bottom-left origin: X=editor X, Y=board height-editor Y. Files are viewed from the top; do not mirror bottom files a second time.\n"
                +"Every copper file is a positive image; X2 Copper,Ln records its physical order, with Top/Inr/Bot role. Inner files are inner-N-copper.gN; stable editor Bottom ID 1 is always the final physical layer. top/bottom-mask are NEGATIVE solder-mask images (openings), with 0.05 mm expansion per pad edge; vias are untented. top/bottom-silk contain references and explicit labels in a portable uppercase engraving font; bottom text is mirrored in top view.\n"
                +"board-outline contains every closed exterior and milling profile on the centreline of its 0.05 mm drawing stroke. Drill files are separate PTH/NPTH, metric with explicit decimal coordinates and tool diameters. Numbered component pads and vias are plated; mechanical project holes are non-plated without any copper annulus, with 0.05 mm solder-mask expansion. An empty drill file means that role has no holes.\n"
                +"placement.csv uses the same bottom-left origin, top-view counter-clockwise rotation and a Side column. Confirm your assembler's bottom-side angle convention. BOM groups complete procurement/fit data for the explicitly selected assembly; see assembly-manifest.json. User CSV fields beginning with spreadsheet formula prefixes are neutralized with an apostrophe.\n"
                +"Fabrication export passed supported DRC/ERC with "+warnings+" warning(s); review DRC.txt. Rules cover copper clearance, mechanical drilled-wall clearance on every copper layer, drilled-wall edge and drill-to-drill spacing, minimum tracks/drills, a 0.10 mm minimum plated annular ring, driven output conflicts and unrouted pin groups. Verified solid/thermal pours and polygonal cutouts are included. Blind/buried/microvias, slotted drills and heterogeneous pad stacks are unsupported and blocked.\n"
                +"Before ordering, inspect all files in an independent Gerber viewer and confirm built-in nominal footprints against the exact vendor package, fabrication limits, thickness, copper weight, solder mask and finish with your manufacturer. Explicit copper/dielectric thickness, material, relative permittivity and loss tangent are nominal metadata in stackup.json. Legacy two-layer projects without an authored stack use nominal 1.6 mm FR4. No impedance certification or copper finish is implied. Complete net class policies are recorded in net-rules.json when authored.\n";
    }
}
