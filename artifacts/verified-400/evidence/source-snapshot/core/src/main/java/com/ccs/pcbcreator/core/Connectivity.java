package com.ccs.pcbcreator.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Logical net union and layer-aware physical copper connectivity using verified filled zone islands. */
public final class Connectivity {
 private static final double CONTACT=1e-7;
 private static final int COMPUTATION_LIMIT=2_000_000;
 private static final class Budget{int operations;void step(){charge(1);}void charge(long work){if(Thread.currentThread().isInterrupted())throw new IllegalArgumentException("Connectivity calculation cancelled");if(work<0||work>COMPUTATION_LIMIT-operations)throw new IllegalArgumentException("Physical connectivity exceeds the 2,000,000-operation budget. Simplify this design before checking or export.");operations+=(int)work;}}
 private Connectivity(){}
 private static String key(String component,String pin){return component+":"+pin;}
 private static boolean named(String net){return net!=null&&!net.isEmpty()&&!net.startsWith("N$");}
 /** Stable pin/junction terminals and explicit scoped labels own graph identity. */
 public static void rebuild(Project project) {
  SchematicTopology.Index topology=new SchematicTopology.Index(project);
  BusTopology.Index buses=new BusTopology.Index(project);
  Union<String> union=new Union<>();
  Map<String,String> namedOwner=new HashMap<>(),localOwner=new HashMap<>(),previousAssignments=new HashMap<>();
  Map<String,Component> components=new HashMap<>();
  for(Component c:project.components){components.put(c.id,c);for(Map.Entry<String,String> net:c.pinNets.entrySet())previousAssignments.put(key(c.id,net.getKey()),net.getValue());}
  for(Junction junction:project.junctions){String terminal=SchematicTopology.Endpoint.junction(junction.id).key();union.add(terminal);previousAssignments.put(terminal,junction.net);}
  for(SchematicBus bus:project.buses)for(BusMember member:bus.members){String terminal=BusTopology.key(member);union.add(terminal);previousAssignments.put(terminal,member.net);if(NetPort.GLOBAL.equals(member.scope))joinNamed(union,namedOwner,member.name,terminal);else joinNamed(union,localOwner,localKey(bus.sheetId,member.name),terminal);}
  for(BusTap tap:project.busTaps)union.join(BusTopology.key(buses.member(tap.busId,tap.memberId)),BusTopology.terminal(tap).key());
  for(BusBinding binding:project.busBindings)for(BusBinding.MemberPair pair:binding.pairs)union.join(BusTopology.key(buses.member(binding.parentBusId,pair.parentMemberId)),BusTopology.key(buses.member(binding.childBusId,pair.childMemberId)));
  for(Wire wire:project.wires){String a=SchematicTopology.start(wire).key(),b=SchematicTopology.end(wire).key();union.join(a,b);if(named(wire.net))joinNamed(union,namedOwner,wire.net,a);}
  for(NetPort port:project.ports){String terminal=SchematicTopology.terminal(port).key();union.add(terminal);if(NetPort.GLOBAL.equals(port.scope))joinNamed(union,namedOwner,port.name,terminal);else joinNamed(union,localOwner,localKey(port.sheetId,port.name),terminal);}
  for(HierarchicalPort port:project.hierarchicalPorts)union.join(SchematicTopology.parent(port).key(),SchematicTopology.child(port).key());
  Map<String,SortedSet<String>> members=new TreeMap<>(),globals=new HashMap<>();
  Map<String,Map<String,SortedSet<String>>> locals=new HashMap<>();
  for(String terminal:union.values())members.computeIfAbsent(union.root(terminal),unused->new TreeSet<>()).add(terminal);
  for(Wire wire:project.wires)if(named(wire.net))globals.computeIfAbsent(union.root(SchematicTopology.start(wire).key()),unused->new TreeSet<>()).add(wire.net);
  for(NetPort port:project.ports){String root=union.root(SchematicTopology.terminal(port).key());if(NetPort.GLOBAL.equals(port.scope))globals.computeIfAbsent(root,unused->new TreeSet<>()).add(port.name);else locals.computeIfAbsent(root,unused->new TreeMap<>()).computeIfAbsent(port.sheetId,unused->new TreeSet<>()).add(port.name);}
  for(SchematicBus bus:project.buses)for(BusMember member:bus.members){String root=union.root(BusTopology.key(member));if(NetPort.GLOBAL.equals(member.scope))globals.computeIfAbsent(root,unused->new TreeSet<>()).add(member.name);else locals.computeIfAbsent(root,unused->new TreeMap<>()).computeIfAbsent(bus.sheetId,unused->new TreeSet<>()).add(member.name);}
  Map<String,String> assigned=new HashMap<>(),renames=new HashMap<>();Set<String> ambiguous=new HashSet<>(),conflicted=new HashSet<>();
  project.netConflicts.clear();
  for(Map.Entry<String,SortedSet<String>> group:members.entrySet()){
   String root=group.getKey();SortedSet<String> globalNames=globals.get(root);Map<String,SortedSet<String>> localNames=locals.get(root);
   String anchor=group.getValue().first();for(String member:group.getValue())if(!member.startsWith("@")){anchor=member;break;}
   String resolved=autoName(anchor);
   if(globalNames!=null&&!globalNames.isEmpty())resolved=globalNames.first();
   else if(localNames!=null&&!localNames.isEmpty()){Map.Entry<String,SortedSet<String>> first=localNames.entrySet().iterator().next();resolved=localName(first.getKey(),first.getValue().first());}
   assigned.put(root,resolved);
   if(globalNames!=null&&globalNames.size()>1){conflicted.add(root);project.netConflicts.add("Connected pins merge differently named global nets: "+String.join(", ",globalNames));}
   if(localNames!=null)for(Map.Entry<String,SortedSet<String>> sheet:localNames.entrySet())if(sheet.getValue().size()>1){conflicted.add(root);project.netConflicts.add("Connected pins merge differently named local nets on sheet "+(sheet.getKey().isEmpty()?"root":sheet.getKey())+": "+String.join(", ",sheet.getValue()));}
  }
  // Resolve policy conflicts before any derived net or copper assignments are published.
  for(Map.Entry<String,SortedSet<String>> group:members.entrySet())if(!conflicted.contains(group.getKey()))for(String terminal:group.getValue())recordRename(renames,ambiguous,previousAssignments.get(terminal),assigned.get(group.getKey()));
  for(Wire wire:project.wires){String root=union.root(SchematicTopology.start(wire).key());if(!conflicted.contains(root))recordRename(renames,ambiguous,wire.net,assigned.get(root));}
  for(String old:ambiguous)renames.remove(old);
  Set<String> activeBefore=new HashSet<>(previousAssignments.values());for(Wire wire:project.wires)activeBefore.add(wire.net);
  NetRules.remapAssignments(project,renames,activeBefore);
  for(Component c:project.components)c.pinNets.clear();
  for(Map.Entry<String,SortedSet<String>> group:members.entrySet()){
   String name=assigned.get(group.getKey());
   for(String terminal:group.getValue()){
    if(!terminal.startsWith("@")){int split=terminal.lastIndexOf(':');Component c=components.get(terminal.substring(0,split));if(c!=null)c.pinNets.put(terminal.substring(split+1),name);}
    if(!conflicted.contains(group.getKey()))recordRename(renames,ambiguous,previousAssignments.get(terminal),name);
   }
  }
  for(SchematicBus bus:project.buses)for(BusMember member:bus.members)member.net=assigned.get(union.root(BusTopology.key(member)));
  for(Junction junction:project.junctions)junction.net=assigned.get(union.root(SchematicTopology.Endpoint.junction(junction.id).key()));
  for(Wire wire:project.wires){
   String root=union.root(SchematicTopology.start(wire).key()),name=assigned.get(root),old=wire.net;
   if(!conflicted.contains(root)||!named(wire.net))wire.net=name;
   if(!conflicted.contains(root))recordRename(renames,ambiguous,old,name);
   List<Point> points=topology.points(wire);wire.points.clear();wire.points.addAll(points);
  }
  for(String old:ambiguous)renames.remove(old);
  for(Track track:project.tracks)if(renames.containsKey(track.net))track.net=renames.get(track.net);
  for(Via via:project.vias)if(renames.containsKey(via.net))via.net=renames.get(via.net);
  for(Zone zone:project.zones)if(renames.containsKey(zone.net))zone.net=renames.get(zone.net);
 }
 private static String localKey(String sheet,String name){return sheet.length()+":"+sheet+":"+name;}
 private static String localName(String sheet,String name){
  try{byte[] digest=MessageDigest.getInstance("SHA-256").digest(localKey(sheet,name).getBytes(StandardCharsets.UTF_8));StringBuilder out=new StringBuilder("N$L");for(int i=0;i<16;i++)out.append(String.format(Locale.ROOT,"%02x",digest[i]&255));return out.toString();}catch(Exception unavailable){throw new IllegalStateException(unavailable);}
 }
 private static void joinNamed(Union<String> union,Map<String,String> owners,String name,String terminal){String owner=owners.putIfAbsent(name,terminal);if(owner!=null)union.join(terminal,owner);}
 private static void recordRename(Map<String,String> renames,Set<String> ambiguous,String old,String name){if(old==null||old.isEmpty())return;String previous=renames.putIfAbsent(old,name);if(previous!=null&&!previous.equals(name))ambiguous.add(old);}
 /** Rename a whole global net, retaining all numbered attachments and physical copper assignments. */
 public static void renameNet(Project project,String oldName,String newName){
  ProjectValidator.netName(oldName,false);ProjectValidator.netName(newName,false);
  BusTopology.validateRename(project,"",oldName,newName,true);
  boolean explicitGlobal=false;for(NetPort port:project.ports)if(NetPort.GLOBAL.equals(port.scope)&&port.name.equals(oldName))explicitGlobal=true;
  for(SchematicBus bus:project.buses)for(BusMember member:bus.members)if(NetPort.GLOBAL.equals(member.scope)&&member.name.equals(oldName))explicitGlobal=true;
  if(oldName.startsWith("N$L")&&!explicitGlobal)throw new IllegalArgumentException("Rename a local net through its sheet-local port labels");
  Set<String> active=new HashSet<>();for(Component c:project.components)active.addAll(c.pinNets.values());for(Wire wire:project.wires)active.add(wire.net);for(Junction junction:project.junctions)active.add(junction.net);for(SchematicBus bus:project.buses)for(BusMember member:bus.members)active.add(member.net);NetRules.remapAssignments(project,Collections.singletonMap(oldName,newName),active);
  for(NetPort port:project.ports)if(NetPort.GLOBAL.equals(port.scope)&&port.name.equals(oldName))port.name=newName;
  for(SchematicBus bus:project.buses)for(BusMember member:bus.members){if(NetPort.GLOBAL.equals(member.scope)&&member.name.equals(oldName))member.name=newName;if(member.net.equals(oldName))member.net=newName;}
  for(Junction junction:project.junctions)if(junction.net.equals(oldName))junction.net=newName;
  for(Wire wire:project.wires)if(wire.net.equals(oldName))wire.net=newName;
  for(Component c:project.components)for(Map.Entry<String,String> net:c.pinNets.entrySet())if(net.getValue().equals(oldName))net.setValue(newName);
  for(Track track:project.tracks)if(track.net.equals(oldName))track.net=newName;
  for(Via via:project.vias)if(via.net.equals(oldName))via.net=newName;
  for(Zone zone:project.zones)if(zone.net.equals(oldName))zone.net=newName;
  rebuild(project);
 }
 /** Rename every matching local label within one page, preserving separate labels on other pages. */
 public static void renameLocalNet(Project project,String sheetId,String oldName,String newName){Project candidate=project.copy();renameLocalCandidate(candidate,sheetId,oldName,newName);ProjectValidator.validate(candidate);publishNetState(project,candidate);}
 private static void renameLocalCandidate(Project project,String sheetId,String oldName,String newName){
  ProjectValidator.netName(oldName,false);ProjectValidator.netName(newName,false);
  BusTopology.validateRename(project,sheetId,oldName,newName,false);
  boolean found=false;for(SchematicBus bus:project.buses)if(bus.sheetId.equals(sheetId))for(BusMember member:bus.members)if(NetPort.LOCAL.equals(member.scope)&&member.name.equals(oldName)){member.name=newName;found=true;}for(NetPort port:project.ports)if(NetPort.LOCAL.equals(port.scope)&&port.sheetId.equals(sheetId)&&port.name.equals(oldName)){port.name=newName;found=true;}
  if(!found)throw new IllegalArgumentException("No matching local net labels on this sheet");rebuild(project);
 }
 /** Inspector helper retains the selected label's global or local scope. */
 public static void renamePortNet(Project project,String portId,String newName){for(NetPort port:project.ports)if(port.id.equals(portId)){if(NetPort.GLOBAL.equals(port.scope))renameNet(project,port.name,newName);else renameLocalNet(project,port.sheetId,port.name,newName);return;}throw new IllegalArgumentException("Missing net port");}

 /**
  * Rename from a selected drawing while preserving global/local label scope and copper identity.
  * A hierarchical local net is edited through labels on the wire's own page; an inherited name
  * with no owner there needs an explicit owner-label edit. A detached candidate makes every
  * validation failure atomic, including missing wires and ambiguous local owners.
  */
 public static void renameWireNet(Project project,String wireId,String newName){
  ProjectValidator.netName(newName,false);
  if(project==null)throw new IllegalArgumentException("Missing project");
  Wire selected=null;for(Wire wire:project.wires)if(wire.id.equals(wireId)){selected=wire;break;}
  if(selected==null)throw new IllegalArgumentException("Missing wire: "+wireId);
  Project candidate=project.copy();ProjectValidator.validate(candidate);rebuild(candidate);
  Wire target=null;for(Wire wire:candidate.wires)if(wire.id.equals(wireId)){target=wire;break;}
  String oldName=target.net;boolean global=false;Set<String> localNames=new TreeSet<>();
  Map<String,Component> components=new HashMap<>();Map<String,Junction> junctions=new HashMap<>();
  for(Component component:candidate.components)components.put(component.id,component);
  for(Junction junction:candidate.junctions)junctions.put(junction.id,junction);
  for(NetPort port:candidate.ports){
   String net=port.junctionId.isEmpty()?components.get(port.componentId).pinNets.get(port.pin):junctions.get(port.junctionId).net;
   if(!oldName.equals(net))continue;
   if(NetPort.GLOBAL.equals(port.scope))global=true;
   else if(target.sheetId.equals(port.sheetId))localNames.add(port.name);
  }
  for(SchematicBus bus:candidate.buses)for(BusMember member:bus.members)if(oldName.equals(member.net)){if(NetPort.GLOBAL.equals(member.scope))global=true;else if(target.sheetId.equals(bus.sheetId))localNames.add(member.name);}
  if(oldName.startsWith("N$L")&&!global){
   if(localNames.isEmpty())throw new IllegalArgumentException("This local net is inherited from another schematic page. Edit its owner label on that page, or place an explicit local label on this wire's page first.");
   if(localNames.size()!=1)throw new IllegalArgumentException("This local net has differently named owner labels on the selected page. Edit those labels explicitly before renaming the wire.");
   renameLocalNet(candidate,target.sheetId,localNames.iterator().next(),newName);
  }else{
   // Wire.net is derived for N$ names. An explicit label preserves a user-requested N$ prefix.
   if(newName.startsWith("N$")&&!global){
    NetPort owner=new NetPort();owner.sheetId=target.sheetId;owner.name=newName;
    owner.componentId=target.fromComponent;owner.pin=target.fromPin;owner.junctionId=target.fromJunction;
    candidate.ports.add(owner);
   }
   renameNet(candidate,oldName,newName);
  }
  ProjectValidator.validate(candidate);
  publishNetState(project,candidate);
 }
 private static void publishNetState(Project project,Project candidate){
  // Preserve existing object identities and geometry; publish only verified net/label state.
  for(int i=0;i<project.buses.size();i++)for(int j=0;j<project.buses.get(i).members.size();j++){BusMember original=project.buses.get(i).members.get(j),changed=candidate.buses.get(i).members.get(j);original.name=changed.name;original.net=changed.net;}
  for(int i=0;i<project.components.size();i++){Component original=project.components.get(i),changed=candidate.components.get(i);original.pinNets.clear();original.pinNets.putAll(changed.pinNets);}
  for(int i=0;i<project.wires.size();i++){Wire original=project.wires.get(i),changed=candidate.wires.get(i);original.net=changed.net;original.points.clear();original.points.addAll(changed.points);}
  for(int i=0;i<project.ports.size();i++)project.ports.get(i).name=candidate.ports.get(i).name;
  for(int i=project.ports.size();i<candidate.ports.size();i++)project.ports.add(candidate.ports.get(i));
  for(int i=0;i<project.junctions.size();i++)project.junctions.get(i).net=candidate.junctions.get(i).net;
  for(int i=0;i<project.tracks.size();i++)project.tracks.get(i).net=candidate.tracks.get(i).net;
  for(int i=0;i<project.vias.size();i++)project.vias.get(i).net=candidate.vias.get(i).net;
  for(int i=0;i<project.zones.size();i++)project.zones.get(i).net=candidate.zones.get(i).net;
  project.netClassAssignments.clear();project.netClassAssignments.putAll(candidate.netClassAssignments);PairRules.publish(project,candidate.differentialPairs);
  project.netConflicts.clear();project.netConflicts.addAll(candidate.netConflicts);
 }
 private static String autoName(String pin){try{byte[] h=MessageDigest.getInstance("SHA-256").digest(pin.getBytes(StandardCharsets.UTF_8));StringBuilder s=new StringBuilder("N$");for(int i=0;i<6;i++)s.append(String.format(Locale.ROOT,"%02x",h[i]&255));return s.toString();}catch(Exception e){throw new IllegalStateException(e);}}
 private static final class Copper {String net;int layer;Component component;Pad pad;Track track;Via via;ZoneFiller.Polygon polygon;Point centre;String terminal;boolean allLayers;double minX,minY,maxX,maxY;Copper(String net,int layer){this.net=net==null?"":net;this.layer=layer;}}
 /** Minimum spanning forest edges between physically disconnected pin groups of each logical net. */
 public static List<Connection> ratsnest(Project p){return ratsnest(p,p.zones.isEmpty()?null:ZoneFiller.fill(p));}
 /** Reuse a detached verified fill for this exact geometry revision; never certify stale or failed copper. */
 public static List<Connection> ratsnest(Project p,ZoneFiller.FillResult fill){
  CopperGraph graph=physicalGraph(p,fill);Budget budget=graph.budget;List<Copper> objects=graph.objects;Map<String,List<Integer>> nets=graph.nets;Union<Integer> u=graph.union;
  List<Connection> result=new ArrayList<>();for(Map.Entry<String,List<Integer>> net:nets.entrySet()){if(net.getKey().isEmpty())continue;List<Integer> pins=new ArrayList<>();for(int i:net.getValue())if(objects.get(i).pad!=null)pins.add(i);if(pins.size()<2)continue;/* Prim on preconnected pin groups: quadratic time, linear memory, no all-edge allocation. */int count=pins.size();boolean[] visited=new boolean[count];double[] distances=new double[count];int[] nearest=new int[count];Arrays.fill(distances,Double.POSITIVE_INFINITY);List<Integer> newly=new ArrayList<>();Integer first=u.root(pins.get(0));for(int i=0;i<count;i++)if(u.root(pins.get(i)).equals(first)){visited[i]=true;newly.add(i);}while(!newly.isEmpty()){for(int a:newly)for(int b=0;b<count;b++)if(!visited[b]){budget.step();double distance=objects.get(pins.get(a)).centre.distance(objects.get(pins.get(b)).centre);if(distance<distances[b]){distances[b]=distance;nearest[b]=a;}}int best=-1;for(int i=0;i<count;i++)if(!visited[i]&&(best<0||distances[i]<distances[best]))best=i;if(best<0)break;result.add(new Connection(net.getKey(),objects.get(pins.get(nearest[best])).centre,objects.get(pins.get(best)).centre));Integer group=u.root(pins.get(best));newly=new ArrayList<>();for(int i=0;i<count;i++)if(!visited[i]&&u.root(pins.get(i)).equals(group)){visited[i]=true;newly.add(i);}}}
  return Collections.unmodifiableList(result);
 }

 /** Stable physical pad identity distinguishes multiple pads carrying the same authored number. */
 public static String padTerminal(String componentId,int physicalPadIndex){return "P:"+componentId+":"+physicalPadIndex;}
 /** Resolve a physical pad by authored number, exact centre and active copper conductivity. */
 public static String terminalKeyForPad(Project p,String componentId,String padNumber,Point centre,int layer){
  Layers.of(p).require(layer);Component c=p.component(componentId);if(c==null||padNumber==null||centre==null||!Double.isFinite(centre.x)||!Double.isFinite(centre.y))throw new IllegalArgumentException("Missing physical pad lookup input");
  Part part=p.part(c.libraryId);if(part==null)throw new IllegalArgumentException("Missing physical pad definition");String found=null;
  for(int index=0;index<part.pads.size();index++){Pad pad=part.pads.get(index);if(pad.number.equals(padNumber)&&(pad.drill>0||layer==(c.bottom?1:0))&&Geometry.padPosition(c,pad).distance(centre)<1e-8){if(found!=null)throw new IllegalArgumentException("Ambiguous co-located physical pads; select an explicit pad");found=padTerminal(c.id,index);}}
  if(found==null)throw new IllegalArgumentException("No physical pad matches this number, centre and copper layer");return found;
 }
 public static String viaTerminal(String viaId){return "V:"+viaId;}
 public static String trackTerminal(String trackId,boolean end){return "T:"+trackId+":"+(end?"end":"start");}
 /** Exact copper partitions for routing preservation; no pair matrix or mutable graph escapes. */
 public static PhysicalSnapshot physicalSnapshot(Project p,ZoneFiller.FillResult fill){
  ProjectValidator.validate(p);
  CopperGraph graph=physicalGraph(p,fill);Map<String,PhysicalTerminal> terminals=new TreeMap<>();
  for(int i=0;i<graph.objects.size();i++){graph.budget.step();Copper o=graph.objects.get(i);String group=o.net+"|"+graph.union.root(i);
   if(o.pad!=null||o.via!=null)terminals.put(o.terminal,new PhysicalTerminal(o.terminal,o.net,o.centre,o.layer,o.allLayers,group));
   else if(o.track!=null){Track t=o.track;String a=trackTerminal(t.id,false),b=trackTerminal(t.id,true);terminals.put(a,new PhysicalTerminal(a,o.net,t.points.get(0),t.layer,false,group));terminals.put(b,new PhysicalTerminal(b,o.net,t.points.get(t.points.size()-1),t.layer,false,group));}
  }
  return new PhysicalSnapshot(terminals);
 }
 public static final class PhysicalTerminal{
  public final String id,net,group;public final Point position;public final int layer;public final boolean allLayers;
  private PhysicalTerminal(String id,String net,Point position,int layer,boolean allLayers,String group){this.id=id;this.net=net;this.position=position;this.layer=layer;this.allLayers=allLayers;this.group=group;}
 }
 public static final class PhysicalSnapshot{
  public final Map<String,PhysicalTerminal> terminals;
  private PhysicalSnapshot(Map<String,PhysicalTerminal> terminals){this.terminals=Collections.unmodifiableMap(new TreeMap<>(terminals));}
  /** Every old anchor stays fixed and each previously connected group remains connected. */
  public void requirePreserves(PhysicalSnapshot before){Map<String,String> mapped=new HashMap<>();for(PhysicalTerminal old:before.terminals.values()){
   if(Thread.currentThread().isInterrupted())throw new IllegalArgumentException("Physical preservation calculation cancelled");
   PhysicalTerminal now=terminals.get(old.id);if(now==null||!old.net.equals(now.net)||!old.position.equals(now.position)||old.layer!=now.layer||old.allLayers!=now.allLayers)throw new IllegalArgumentException("Routing changed a fixed physical terminal: "+old.id);
   String previous=mapped.putIfAbsent(old.group,now.group);if(previous!=null&&!previous.equals(now.group))throw new IllegalArgumentException("Routing disconnected a pre-existing physical terminal group: "+old.id);
  }}
 }
 private static final class CopperGraph{final Budget budget;final List<Copper> objects;final Map<String,List<Integer>> nets;final Union<Integer> union;CopperGraph(Budget b,List<Copper> o,Map<String,List<Integer>> n,Union<Integer> u){budget=b;objects=o;nets=n;union=u;}}
 private static CopperGraph physicalGraph(Project p,ZoneFiller.FillResult fill){
  Layers.Snapshot layers=Layers.of(p);for(Track track:p.tracks)layers.require(track.layer);for(Zone zone:p.zones)layers.require(zone.layer);NetRules.of(p);
  if(fill!=null&&!fill.valid())throw new IllegalArgumentException("Copper zone fill failed: "+fill.issues);
  if(!p.zones.isEmpty()&&(fill==null||!ZoneFiller.fingerprint(p).equals(fill.fingerprint)||fill.zones.size()!=p.zones.size()))throw new IllegalArgumentException("Copper zone fill is missing or stale; refill this geometry before checking connectivity");
  if(p.zones.isEmpty()&&fill!=null&&!fill.zones.isEmpty())throw new IllegalArgumentException("Copper zone fill is stale for a document without zones");
  // A small source can expand many repeated footprint pads; bound the copper graph before allocation.
  long copperObjects=(long)p.tracks.size()+p.vias.size();for(Component c:p.components){Part part=p.part(c.libraryId);if(part!=null)copperObjects+=part.pads.size();}if(fill!=null)for(ZoneFiller.FilledZone zone:fill.zones)copperObjects+=zone.polygons.size();
  if(copperObjects>50000)throw new IllegalArgumentException("Physical connectivity exceeds its 50000 copper-object budget; simplify this design before checking or export");
  Budget budget=new Budget();List<Copper> objects=new ArrayList<>();Map<String,List<Integer>> nets=new TreeMap<>();for(Component c:p.components){Part part=p.part(c.libraryId);if(part==null)continue;int physicalPad=0;for(Pad pad:part.pads){String terminal=padTerminal(c.id,physicalPad++);String net=c.pinNets.get(pad.number);if(net==null)net="";Copper o=new Copper(net,c.bottom?1:0);o.component=c;o.pad=pad;o.terminal=terminal;o.centre=Geometry.padPosition(c,pad);o.allLayers=pad.drill>0;add(objects,nets,o);}}
  for(Track t:p.tracks)if(t.points.size()>=2){Copper o=new Copper(t.net,t.layer);o.track=t;add(objects,nets,o);}for(Via v:p.vias){Copper o=new Copper(v.net,0);o.via=v;o.terminal=viaTerminal(v.id);o.centre=new Point(v.x,v.y);o.allLayers=true;add(objects,nets,o);}
  if(fill!=null){Map<String,Zone> sources=new HashMap<>();for(Zone zone:p.zones)sources.put(zone.id,zone);Set<String> used=new HashSet<>();for(ZoneFiller.FilledZone zone:fill.zones){Zone source=sources.get(zone.id);if(source==null||!used.add(zone.id)||source.layer!=zone.layer||!source.net.equals(zone.net))throw new IllegalArgumentException("Copper zone fill does not match its source definitions");for(ZoneFiller.Polygon island:zone.polygons){budget.charge(ZoneGeometry.vertices(island));Copper object=new Copper(zone.net,zone.layer);object.polygon=island;object.centre=new Point((island.minX+island.maxX)/2,(island.minY+island.maxY)/2);add(objects,nets,object);}}}
  Union<Integer> u=new Union<>();for(int i=0;i<objects.size();i++){u.add(i);bounds(objects.get(i));}/* Sweep broadphase rejects disjoint bounding boxes before exact geometry. */for(List<Integer> indexes:nets.values()){indexes.sort(Comparator.comparingDouble(i->objects.get(i).minX));for(int ai=0;ai<indexes.size();ai++)for(int bi=ai+1;bi<indexes.size();bi++){budget.step();int a=indexes.get(ai),b=indexes.get(bi);Copper ca=objects.get(a),cb=objects.get(b);if(cb.minX>ca.maxX+CONTACT)break;if(cb.minY>ca.maxY+CONTACT||cb.maxY<ca.minY-CONTACT)continue;if((ca.allLayers||cb.allLayers||ca.layer==cb.layer)&&touch(ca,cb,budget))u.join(a,b);}}
  return new CopperGraph(budget,objects,nets,u);
 }
 private static void add(List<Copper> objects,Map<String,List<Integer>> nets,Copper o){nets.computeIfAbsent(o.net,k->new ArrayList<>()).add(objects.size());objects.add(o);}
 private static void bounds(Copper o){if(o.polygon!=null){o.minX=o.polygon.minX;o.minY=o.polygon.minY;o.maxX=o.polygon.maxX;o.maxY=o.polygon.maxY;}else if(o.pad!=null){double cs=Math.abs(Math.cos(Math.toRadians(o.component.rotation))),sn=Math.abs(Math.sin(Math.toRadians(o.component.rotation)));double x=(o.pad.width*cs+o.pad.height*sn)/2,y=(o.pad.width*sn+o.pad.height*cs)/2;o.minX=o.centre.x-x;o.maxX=o.centre.x+x;o.minY=o.centre.y-y;o.maxY=o.centre.y+y;}else if(o.via!=null){double r=o.via.diameter/2;o.minX=o.centre.x-r;o.maxX=o.centre.x+r;o.minY=o.centre.y-r;o.maxY=o.centre.y+r;}else{o.minX=o.minY=Double.POSITIVE_INFINITY;o.maxX=o.maxY=Double.NEGATIVE_INFINITY;for(Point p:o.track.points){o.minX=Math.min(o.minX,p.x);o.maxX=Math.max(o.maxX,p.x);o.minY=Math.min(o.minY,p.y);o.maxY=Math.max(o.maxY,p.y);}double r=o.track.width/2;o.minX-=r;o.minY-=r;o.maxX+=r;o.maxY+=r;}}
 private static boolean touch(Copper a,Copper b,Budget budget){if(a.polygon!=null||b.polygon!=null)return zoneTouch(a,b,budget);if(a.track!=null&&b.track!=null){for(int i=1;i<a.track.points.size();i++)for(int j=1;j<b.track.points.size();j++){budget.step();if(Geometry.segmentDistance(a.track.points.get(i-1),a.track.points.get(i),b.track.points.get(j-1),b.track.points.get(j))<=(a.track.width+b.track.width)/2+CONTACT)return true;}return false;}if(a.track!=null)return trackTouch(a.track,b,budget);if(b.track!=null)return trackTouch(b.track,a,budget);if(a.via!=null&&b.via!=null)return a.centre.distance(b.centre)<=(a.via.diameter+b.via.diameter)/2+CONTACT;if(a.pad!=null&&b.via!=null)return Geometry.padDistance(a.component,a.pad,b.centre)<=b.via.diameter/2+CONTACT;if(b.pad!=null&&a.via!=null)return Geometry.padDistance(b.component,b.pad,a.centre)<=a.via.diameter/2+CONTACT;return padsTouch(a,b);}
 /** Charge boundary work before exact geometry, including every void ring and track segment. */
 private static boolean zoneTouch(Copper a,Copper b,Budget budget){
  Copper zone=a.polygon!=null?a:b,other=a.polygon!=null?b:a;int vertices=ZoneGeometry.vertices(zone.polygon);
  if(other.polygon!=null){budget.charge((long)vertices*ZoneGeometry.vertices(other.polygon));return ZoneGeometry.touches(zone.polygon,other.polygon);}
  if(other.pad!=null){budget.charge((long)vertices*4);return ZoneGeometry.touches(zone.polygon,other.component,other.pad);}
  if(other.via!=null){budget.charge(vertices);return ZoneGeometry.touches(zone.polygon,other.via);}
  budget.charge((long)vertices*Math.max(1,other.track.points.size()-1)*4);return ZoneGeometry.touches(zone.polygon,other.track);
 }
 private static boolean trackTouch(Track t,Copper b,Budget budget){for(int i=1;i<t.points.size();i++){budget.step();Point f=t.points.get(i-1),to=t.points.get(i);double d=b.pad!=null?Geometry.segmentPadDistance(b.component,b.pad,f,to):Geometry.pointSegmentDistance(b.centre,f,to)-b.via.diameter/2;if(d<=t.width/2+CONTACT)return true;}return false;}
 private static boolean padsTouch(Copper a,Copper b){if(Geometry.padDistance(a.component,a.pad,b.centre)<=0||Geometry.padDistance(b.component,b.pad,a.centre)<=0)return true;/* Conservatively use footprint boundary segments; do not join merely by bounding circles. */for(Point[] edge:boundary(a)){double radius=a.pad.round?Math.min(a.pad.width,a.pad.height)/2:0;if(Geometry.segmentPadDistance(b.component,b.pad,edge[0],edge[1])<=radius+CONTACT)return true;}return false;}
 private static List<Point[]> boundary(Copper o){Pad p=o.pad;List<Point[]> edges=new ArrayList<>();if(p.round){double ax=p.width>p.height?(p.width-p.height)/2:0,ay=p.height>p.width?(p.height-p.width)/2:0;edges.add(new Point[]{offset(o,-ax,-ay),offset(o,ax,ay)});}else{Point[] pts={offset(o,-p.width/2,-p.height/2),offset(o,p.width/2,-p.height/2),offset(o,p.width/2,p.height/2),offset(o,-p.width/2,p.height/2)};for(int i=0;i<4;i++)edges.add(new Point[]{pts[i],pts[(i+1)%4]});}return edges;}
 private static Point offset(Copper o,double x,double y){double a=Math.toRadians(o.component.rotation);return new Point(o.centre.x+x*Math.cos(a)-y*Math.sin(a),o.centre.y+x*Math.sin(a)+y*Math.cos(a));}
 static final class Union<T>{private final Map<T,T> parent=new LinkedHashMap<>();void add(T x){parent.putIfAbsent(x,x);}T root(T x){add(x);T r=x;while(!parent.get(r).equals(r))r=parent.get(r);while(!parent.get(x).equals(x)){T n=parent.get(x);parent.put(x,r);x=n;}return r;}void join(T a,T b){T ar=root(a),br=root(b);if(!ar.equals(br))parent.put(br,ar);}Set<T> values(){return new LinkedHashSet<>(parent.keySet());}}
}
