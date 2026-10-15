import com.ccs.pcbcreator.core.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Standalone fixture author; independent Python interprets the emitted CSV and source identity. */
public final class AssemblyReferenceFixtures {
    public static void main(String[] args) throws Exception {
        Project p = Project.blank("Exact grouped references");
        String[] refs = {"R 1", "R\t2", "R\n3", "R\"4", "R Ω", "  =SUM(1,2)", "@DNP"};
        for (int i = 0; i < refs.length; i++) {
            Component c = new Component();
            c.id = "csv-reference-" + i;
            c.libraryId = "resistor_0805";
            c.reference = refs[i];
            c.value = "10k";
            c.fitted = i != refs.length - 1;
            p.components.add(c);
        }
        Path directory = Path.of(args[0]);
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("source.pcbcreator"), ProjectCodec.encode(p), StandardCharsets.UTF_8);
        Files.writeString(directory.resolve("BOM.csv"), AssemblyExporter.bom(p, ""), StandardCharsets.UTF_8);
    }
}
