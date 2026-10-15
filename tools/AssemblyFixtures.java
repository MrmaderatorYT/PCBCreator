import com.ccs.pcbcreator.core.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Interchange fixtures intentionally exercise quotes, Unicode, explicit empty and both sides. */
public final class AssemblyFixtures {
    public static void main(String[] args)throws Exception {
        Path root=Paths.get(args[0]);
        Project p=Project.demo();p.name="Assembly Ω & variants";
        Component resistor=p.components.stream().filter(c->c.libraryId.startsWith("resistor_")).findFirst().get();
        Component led=p.components.stream().filter(c->c.libraryId.startsWith("led_")).findFirst().get();
        resistor.manufacturer="Maker Ω";resistor.mpn="BASE-1";resistor.supplier="Supplier, \"quoted\"";resistor.supplierPartNumber="  =SUM(1,2)";resistor.assemblyNotes="First line\nSecond line & notes";
        AssemblyVariant variant=new AssemblyVariant();variant.id="economy";variant.name="Economy";variant.description="Two-line\nvariant description";
        AssemblyOverride alternate=new AssemblyOverride();alternate.value="2k";alternate.mpn="";alternate.manufacturer="Alternate vendor";variant.overrides.put(resistor.id,alternate);
        AssemblyOverride dnp=new AssemblyOverride();dnp.fitted=false;variant.overrides.put(led.id,dnp);p.variants.add(variant);
        emit(root,"demo-base",p,"",true);emit(root,"demo-economy",p,variant.id,true);
        Project bottom=Project.blank("Bottom assembly");bottom.boardWidth=60;bottom.boardHeight=40;
        Component c=new Component();c.id="bottom-part";c.libraryId="resistor_0805";c.reference="R1";c.x=20;c.y=10;c.rotation=37;c.bottom=true;bottom.components.add(c);
        BoardCutout cutout=new BoardCutout();cutout.points.addAll(Arrays.asList(new Point(3,3),new Point(9,3),new Point(9,9),new Point(3,9)));BoardGeometry.setContours(bottom,Arrays.asList(new Point(0,0),new Point(60,0),new Point(60,20),new Point(30,20),new Point(30,40),new Point(0,40)),Arrays.asList(cutout));
        emit(root,"bottom-cutout",bottom,"",true);
        c.x=-25;c.y=80;c.fitted=false;c.value="Outside-board draft must remain visible";emit(root,"outside-draft",bottom,"",false);
    }
    private static void emit(Path root,String name,Project p,String id,boolean fabrication)throws Exception {
        Path folder=root.resolve(name);Files.createDirectories(folder);write(folder.resolve("source.pcbcreator"),ProjectCodec.encode(p));write(folder.resolve("selection.txt"),id);
        for(Map.Entry<String,String> file:AssemblyExporter.files(p,id).entrySet())write(folder.resolve(file.getKey()),file.getValue());
        if(fabrication){Path cam=folder.resolve("fabrication");Files.createDirectories(cam);for(Map.Entry<String,String> file:ManufacturingExporter.export(p,id).entrySet())write(cam.resolve(file.getKey()),file.getValue());}
    }
    private static void write(Path path,String text)throws Exception{Files.write(path,text.getBytes(StandardCharsets.UTF_8));}
}
