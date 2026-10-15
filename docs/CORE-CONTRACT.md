# Core contract (Java 11, no Android dependencies)
Package com.ccs.pcbcreator.core. All lengths mm. PCB origin top left, +y down. Rotation degrees clockwise. Schematic positions independent of PCB positions. Core model mutable only within EditorSession.edit(String, Consumer<Project>) then deep copy for history. Public fields intentional for serialization/editor snapshots; methods validate at boundaries.

Board contours: Project.outline List<Point> (empty = legacy coordinate rectangle); Project.cutouts List<BoardCutout> (id,points,copy); BoardGeometry.of(Project) returns immutable contours/exact material Snapshot; BoardGeometry.setContours(Project,outer,cutouts) validates a detached replacement inside EditorSession.edit; BoardGeometry.clearThreadCache() releases the one-entry exact structural cache on the calling thread. See BOARD-OUTLINE.md for coordinate, validation, budget and interchange contracts.

Project: String id,name; double boardWidth=100,boardHeight=80; int copperLayers=2; Rules rules; List<Component> components; List<Wire> wires; List<Track> tracks; List<Via> vias; List<Label> labels; List<Zone> zones; long modified; Project.copy(); Project.component(String id); Project.nextReference(String prefix); static Project.blank(String name); static Project.demo();
Component: String id,libraryId,reference,value; double sx,sy,x,y,rotation,schematicRotation; boolean bottom,locked; Map<String,String> pinNets; Component.copy();
Wire: String id,fromComponent,fromPin,toComponent,toPin,net; List<Point> points; Wire.copy();
Track: String id,net; int layer=0; double width=.3; List<Point> points; Track.copy();
Via: String id,net; double x,y,diameter=.7,drill=.3; Via.copy();
Label: String id,text; double x,y,size=1.2; int layer=2; Label.copy();
Zone: String id,net; int layer=0; List<Point> points; Zone.copy(); (do not export unfilled polygons as connected copper)
Rules: double clearance=.2,minTrack=.2,minDrill=.3,edgeClearance=.3; Rules.copy();
Point: final double x,y; constructor Point(double,double); distance(Point).
Library: static List<Part> all(); static Part get(String id); static List<Part> search(String q).
Part: final String id,name,category,prefix,defaultValue; final double width,height; final List<Pin> pins; final List<Pad> pads.
Pin: final String number,name,type; final double x,y. type passive,input,output,power_in,power_out,no_connect. Symbol pin coords relative center; terminal point used for wires.
Pad: final String number; final double x,y,width,height,drill; boolean round; through-hole if drill>0 else SMD.
Geometry: static Point padPosition(Component,Pad); static Point pinPosition(Component,Pin); static double pointSegmentDistance(Point,Point,Point); static double segmentDistance(Point,Point,Point,Point).
Connectivity: static void rebuild(Project); Wire endpoint pin pairs are authoritative, assigned net deterministic, propagate Component.pinNets, preserve user net labels unless merging differently named nets (report issue). Track nets reference logical wire nets, blank unassigned components remain blank. static List<Connection> ratsnest(Project); Connection final String net; final Point from,to; physical connectivity layer aware via tracks/vias.

EditorSession: constructor Project; Project project(); void edit(String,Consumer<Project>); boolean undo(),redo(); boolean canUndo(),canRedo(); boolean isDirty(); void markSaved(); String undoLabel(); history max100; edit recalculates connectivity and rejects malformed data; mutations only on successful copy. select/view state owned by Android UI.
ProjectCodec: static String encode(Project); static Project decode(String) throws IllegalArgumentException; bounded v1 JSON, reject invalid IDs/pins/nonfinite/dimensions/counts, preserve all fields. no external dependencies.

RulesChecker (agent 2): static List<Issue> check(Project); Issue final String severity,code,message,objectId; final double x,y. DRC clearances widths drills board edges/unrouted and ERC unconnected pins/conflicting power outputs. No falsely certifying unsupported copper zones or complex rules.
ManufacturingExporter (agent 2): static Map<String,String> export(Project); filenames to contents, top/bottom Gerber copper, mask, silk, outline, Excellon PTH/NPTH drill, BOM.csv, placement.csv, netlist.json, README fabrication instructions. Reject failed critical DRC and unsupported/unfilled zones, do not silently omit objects. static String svg(Project,boolean schematic); static String bom(Project); static String spice(Project) if feasible.
