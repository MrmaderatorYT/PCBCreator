package com.ccs.pcbcreator.core;

import java.util.*;

/** Aggregate root. Mutate an editor-owned copy through EditorSession.edit. */
public final class Project {
 public String id=Ids.newId(),name="Untitled";
 public double boardWidth=100,boardHeight=80;
 /** Empty means the legacy 0..width/height rectangle; otherwise vertices close implicitly. */
 public final List<Point> outline=new ArrayList<>();
 /** Unplated polygonal milling voids, distinct from circular drilled NPTH holes. */
 public final List<BoardCutout> cutouts=new ArrayList<>();
 public int copperLayers=2;
 /** Null is the original two-layer nominal 1.6 mm stack only. */
 public LayerStack stackup;
 public Rules rules=new Rules();
 public final List<NetClass> netClasses=new ArrayList<>();
 public final Map<String,String> netClassAssignments=new LinkedHashMap<>();
 /** Explicit stable positive/negative pair policies. */
 public final List<DifferentialPair> differentialPairs=new ArrayList<>();
 public final List<CoupledRoute> coupledRoutes=new ArrayList<>();
 /** Immutable authored definitions travel with the project; built-ins cannot be shadowed. */
 public final List<Part> customParts=new ArrayList<>();
 /** Assembly options share one board; the selected variant belongs to workspace navigation state. */
 public final List<AssemblyVariant> variants=new ArrayList<>();
 public final List<SchematicSheet> sheets=new ArrayList<>();
 public final List<Junction> junctions=new ArrayList<>();
 public final List<HierarchicalPort> hierarchicalPorts=new ArrayList<>();
 /** Ordered explicit schematic bundles; members retain identity across reordering. */
 public final List<SchematicBus> buses=new ArrayList<>();
 public final List<BusTap> busTaps=new ArrayList<>();
 public final List<BusBinding> busBindings=new ArrayList<>();
 public final List<Component> components=new ArrayList<>();
 public final List<Wire> wires=new ArrayList<>();
 /** Pin-anchored global net labels also preserve named single-pin nets. */
 public final List<NetPort> ports=new ArrayList<>();
 public final List<Track> tracks=new ArrayList<>();
 public final List<Via> vias=new ArrayList<>();
 /** Circular mechanical NPTH holes pass through every copper layer without a plated annulus. */
 public final List<Hole> holes=new ArrayList<>();
 public final List<Label> labels=new ArrayList<>();
 public final List<Zone> zones=new ArrayList<>();
 /** Derived conflicts retained by rebuilding; not a separate source of logical net truth. */
 public final List<String> netConflicts=new ArrayList<>();
 public long modified=System.currentTimeMillis();
 public Project copy(){Project p=new Project();p.id=id;p.name=name;p.boardWidth=boardWidth;p.boardHeight=boardHeight;p.copperLayers=copperLayers;p.outline.addAll(outline);for(BoardCutout cutout:cutouts)p.cutouts.add(cutout.copy());p.rules=rules.copy();p.stackup=stackup==null?null:stackup.copy();for(NetClass netClass:netClasses)p.netClasses.add(netClass.copy());p.netClassAssignments.putAll(netClassAssignments);for(DifferentialPair pair:differentialPairs)p.differentialPairs.add(pair.copy());for(CoupledRoute route:coupledRoutes)p.coupledRoutes.add(route.copy());p.modified=modified;p.customParts.addAll(customParts);for(AssemblyVariant variant:variants)p.variants.add(variant.copy());for(SchematicSheet sheet:sheets)p.sheets.add(sheet.copy());for(Junction junction:junctions)p.junctions.add(junction.copy());for(HierarchicalPort port:hierarchicalPorts)p.hierarchicalPorts.add(port.copy());for(SchematicBus bus:buses)p.buses.add(bus.copy());for(BusTap tap:busTaps)p.busTaps.add(tap.copy());for(BusBinding binding:busBindings)p.busBindings.add(binding.copy());for(Component c:components)p.components.add(c.copy());for(Wire w:wires)p.wires.add(w.copy());for(NetPort port:ports)p.ports.add(port.copy());for(Track t:tracks)p.tracks.add(t.copy());for(Via v:vias)p.vias.add(v.copy());for(Hole h:holes)p.holes.add(h.copy());for(Label l:labels)p.labels.add(l.copy());for(Zone z:zones)p.zones.add(z.copy());p.netConflicts.addAll(netConflicts);return p;}
 /** Resolve a definition against this document, always giving built-ins their original identity. */
 public Part part(String id){Part builtIn=Library.get(id);if(builtIn!=null)return builtIn;for(Part part:customParts)if(part.id.equals(id))return part;return null;}
 /** Snapshot of available built-in and embedded definitions. */
 public List<Part> allParts(){List<Part> parts=new ArrayList<>(Library.all());parts.addAll(customParts);return Collections.unmodifiableList(parts);}
 public List<Part> searchParts(String query){String term=query==null?"":query.trim().toLowerCase(Locale.ROOT);List<Part> result=new ArrayList<>();for(Part part:allParts())if((part.id+" "+part.name+" "+part.category+" "+part.defaultValue).toLowerCase(Locale.ROOT).contains(term))result.add(part);return Collections.unmodifiableList(result);}
 public Component component(String id){for(Component c:components)if(c.id.equals(id))return c;return null;}
 public String nextReference(String prefix){Set<String> used=new HashSet<>();for(Component c:components)used.add(c.reference);for(int i=1;i<Integer.MAX_VALUE;i++){String ref=prefix+i;if(!used.contains(ref))return ref;}throw new IllegalStateException("Reference space exhausted");}
 public static Project blank(String name){Project p=new Project();p.name=name==null||name.trim().isEmpty()?"Untitled":name.trim();return p;}
 /** Routed LED demonstrator with three components and three logical nets. */
 public static Project demo(){Project p=blank("LED current limiter");p.boardWidth=60;p.boardHeight=40;Component j=placed("header_1x02","J1","Power",12,20,12,20),r=placed("resistor_axial","R1","1k",28,18,30,20),d=placed("led_5mm","D1","RED",44,20,48,20);j.schematicRotation=180;d.schematicRotation=180;p.components.add(j);p.components.add(r);p.components.add(d);wire(p,j,"1",r,"1","VCC");wire(p,r,"2",d,"2","LED");wire(p,d,"1",j,"2","GND");Wire supply=p.wires.get(0);supply.points.add(1,new Point(20,21.27));supply.points.add(2,new Point(20,20));Wire ground=p.wires.get(2);ground.points.add(1,new Point(60,20));ground.points.add(2,new Point(60,10));ground.points.add(3,new Point(18,10));Connectivity.rebuild(p);route(p,j,"1",r,"1","VCC");Track led=new Track();led.net="LED";led.width=.5;led.points.add(Geometry.padPosition(r,p.part(r.libraryId).pad("2")));led.points.add(new Point(33.08,14));led.points.add(new Point(45.27,14));led.points.add(Geometry.padPosition(d,p.part(d.libraryId).pad("2")));p.tracks.add(led);Track g=new Track();g.net="GND";g.width=.5;g.points.add(Geometry.padPosition(d,p.part(d.libraryId).pad("1")));g.points.add(new Point(44,30));g.points.add(new Point(12,30));g.points.add(Geometry.padPosition(j,p.part(j.libraryId).pad("2")));p.tracks.add(g);return p;}
 private static Component placed(String part,String ref,String value,double x,double y,double sx,double sy){Component c=new Component();c.libraryId=part;c.reference=ref;c.value=value;c.x=x;c.y=y;c.sx=sx;c.sy=sy;return c;}
 private static void wire(Project p,Component a,String ap,Component b,String bp,String net){Wire w=new Wire();w.fromComponent=a.id;w.fromPin=ap;w.toComponent=b.id;w.toPin=bp;w.net=net;w.points.add(Geometry.pinPosition(a,p.part(a.libraryId).pin(ap)));w.points.add(Geometry.pinPosition(b,p.part(b.libraryId).pin(bp)));p.wires.add(w);}
 private static void route(Project p,Component a,String ap,Component b,String bp,String net){Track t=new Track();t.net=net;t.width=.5;t.points.add(Geometry.padPosition(a,p.part(a.libraryId).pad(ap)));t.points.add(Geometry.padPosition(b,p.part(b.libraryId).pad(bp)));p.tracks.add(t);}
}
