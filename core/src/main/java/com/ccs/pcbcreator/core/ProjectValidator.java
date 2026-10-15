package com.ccs.pcbcreator.core;

import java.util.*;

/** Structural input validation shared by transactions and file decoding. DRC is a separate concern. */
public final class ProjectValidator {
 public static final int MAX_COMPONENTS=2000,MAX_OBJECTS=10000,MAX_POINTS=200000;
 private ProjectValidator(){}
 public static void validate(Project p){if(p==null)bad("Missing project");identifier(p.id,"project ID");text(p.name,"project name",256,false);range(p.boardWidth,1,10000,"board width");range(p.boardHeight,1,10000,"board height");Layers.of(p);NetRules.of(p);if(p.modified<0)bad("Invalid modification time");if(p.rules==null)bad("Missing design rules");range(p.rules.clearance,.001,100,"clearance");range(p.rules.minTrack,.001,100,"minimum track width");range(p.rules.minDrill,.001,100,"minimum drill");range(p.rules.edgeClearance,.001,100,"edge clearance");PartValidator.validateAll(p.customParts);limit(p.components.size(),MAX_COMPONENTS,"components");int count=p.components.size()+p.wires.size()+p.ports.size()+p.tracks.size()+p.vias.size()+p.holes.size()+p.labels.size()+p.zones.size()+p.sheets.size()+p.junctions.size()+p.hierarchicalPorts.size()+BusTopology.objectCount(p)+p.cutouts.size()+p.netClasses.size()+p.differentialPairs.size()+p.coupledRoutes.size();limit(count,MAX_OBJECTS,"objects");Set<String> ids=new HashSet<>(),refs=new HashSet<>();Map<String,Component> components=new HashMap<>();int points=p.outline.size();BoardGeometry.of(p);for(BoardCutout cutout:p.cutouts){unique(cutout.id,ids);points+=cutout.points.size();}SchematicTopology.validate(p,ids);points+=BusTopology.validate(p,ids);for(NetClass netClass:p.netClasses)unique(netClass.id,ids);PairRules.validate(p,ids);
  for(Component c:p.components){if(c==null)bad("Null component");unique(c.id,ids);text(c.reference,"reference",64,false);if(!refs.add(c.reference.toUpperCase(Locale.ROOT)))bad("Duplicate reference: "+c.reference);text(c.value,"value",512,true);Part part=p.part(c.libraryId);if(part==null)bad("Unknown part: "+c.libraryId);coord(c.x);coord(c.y);coord(c.sx);coord(c.sy);range(c.rotation,-100000,100000,"rotation");range(c.schematicRotation,-100000,100000,"schematic rotation");components.put(c.id,c);if(c.pinNets.size()>part.pins.size())bad("Too many pin assignments");for(Map.Entry<String,String> n:c.pinNets.entrySet()){if(part.pin(n.getKey())==null)bad("Unknown pin: "+n.getKey());net(n.getValue());}}
  for(Wire w:p.wires){if(w==null)bad("Null wire");unique(w.id,ids);net(w.net);points+=points(w.points,0,"wire");}
  for(NetPort port:p.ports){if(port==null)bad("Null net port");unique(port.id,ids);netName(port.name,false);}
  for(Track t:p.tracks){if(t==null)bad("Null track");unique(t.id,ids);net(t.net);layer(t.layer,p.copperLayers);range(t.width,.001,100,"track width");points+=points(t.points,2,"track");}
  for(Via v:p.vias){if(v==null)bad("Null via");unique(v.id,ids);net(v.net);coord(v.x);coord(v.y);range(v.diameter,.001,100,"via diameter");range(v.drill,.001,100,"via drill");if(v.drill>=v.diameter)bad("Via drill must be smaller than copper diameter");}
  for(Hole h:p.holes){if(h==null)bad("Null hole");unique(h.id,ids);coord(h.x);coord(h.y);range(h.diameter,.001,100,"NPTH diameter");}
  for(Label l:p.labels){if(l==null)bad("Null label");unique(l.id,ids);text(l.text,"label",4096,true);coord(l.x);coord(l.y);range(l.size,.1,100,"label size");if(l.layer!=2&&l.layer!=3)bad("Labels must be on top or bottom silkscreen");}
  for(Zone z:p.zones){if(z==null)bad("Null zone");unique(z.id,ids);net(z.net);layer(z.layer,p.copperLayers);if(z.connectionMode==null)bad("Missing zone connection mode");range(z.thermalGap,.01,10,"thermal gap");range(z.thermalSpokeWidth,.01,10,"thermal spoke width");range(z.thermalAngle,-360,360,"thermal angle");if(z.thermalMinSpokes<1||z.thermalMinSpokes>4)bad("Thermal minimum spoke count must be 1..4");points+=points(z.points,3,"zone");}
  PairRules.validateRoutes(p,ids);Assembly.validate(p,ids);int assemblyObjects=p.variants.size();for(AssemblyVariant variant:p.variants)assemblyObjects+=variant.overrides.size();limit(count+assemblyObjects,MAX_OBJECTS,"objects");
  limit(points,MAX_POINTS,"polyline points");
 }
 private static void endpoint(Project p,Map<String,Component> components,String id,String pin){Component c=components.get(id);if(c==null)bad("Wire refers to missing component: "+id);if(p.part(c.libraryId).pin(pin)==null)bad("Wire refers to missing pin: "+pin);}
 private static void layer(int layer,int count){if(layer<0||layer>=count)bad("Invalid copper layer: "+layer);}
 private static int points(List<Point> points,int min,String type){if(points.size()<min)bad(type+" needs at least "+min+" points");limit(points.size(),MAX_POINTS,type+" points");for(Point p:points){if(p==null)bad("Null coordinate");coord(p.x);coord(p.y);}return points.size();}
 private static void unique(String id,Set<String> ids){identifier(id,"object ID");if(!ids.add(id))bad("Duplicate object ID: "+id);}
 private static void identifier(String id,String field){if(id==null||!id.matches("[A-Za-z0-9_.:-]{1,128}"))bad("Invalid "+field);}
 private static void net(String value){netName(value,true);}
 static void netName(String value,boolean empty){text(value,"net name",128,empty);}
 private static void text(String value,String field,int max,boolean empty){if(value==null||value.length()>max||!empty&&value.trim().isEmpty())bad("Invalid "+field);for(int i=0;i<value.length();i++){char c=value.charAt(i);if(c<32&&c!='\n'&&c!='\t')bad("Invalid control character in "+field);if(Character.isHighSurrogate(c)){if(i+1>=value.length()||!Character.isLowSurrogate(value.charAt(++i)))bad("Invalid Unicode in "+field);}else if(Character.isLowSurrogate(c))bad("Invalid Unicode in "+field);}}
 private static void coord(double d){range(d,-1000000,1000000,"coordinate");}
 private static void range(double d,double min,double max,String field){if(!Double.isFinite(d)||d<min||d>max)bad("Invalid "+field+": "+d);}
 private static void limit(int count,int max,String field){if(count>max)bad("Too many "+field+" (maximum "+max+")");}
 private static void bad(String message){throw new IllegalArgumentException(message);}
}
