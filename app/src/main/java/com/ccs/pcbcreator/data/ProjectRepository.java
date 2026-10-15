package com.ccs.pcbcreator.data;

import android.content.Context;
import android.util.AtomicFile;

import com.ccs.pcbcreator.core.Project;
import com.ccs.pcbcreator.core.ProjectCodec;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Internal atomic repository. All instances share process file ownership with ProjectStore. */
public final class ProjectRepository {
    public static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final Object FILE_LOCK = new Object();
    private final File directory;

    /** A project picker retains only metadata, never every complete board in memory. */
    public static final class Summary {
        public final String id, name;
        public final int componentCount;
        public final long modified;

        private Summary(Project project) {
            id = project.id;
            name = project.name;
            componentCount = project.components.size();
            modified = project.modified;
        }
    }

    public ProjectRepository(Context context) throws IOException {
        this(context.getFilesDir());
    }

    ProjectRepository(File files) throws IOException {
        directory = new File(files, "projects");
        synchronized (FILE_LOCK) {
            if (!directory.isDirectory() && !directory.mkdirs())
                throw new IOException("Cannot create project directory");
        }
    }

    private AtomicFile file(String id) throws IOException {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,100}"))
            throw new IOException("Invalid project identifier");
        return new AtomicFile(new File(directory, id + ".pcb.json"));
    }

    public Project load(String id) throws IOException {
        synchronized (FILE_LOCK) {
            return loadLocked(id);
        }
    }

    private Project loadLocked(String id) throws IOException {
        try (InputStream in = file(id).openRead()) {
            return ProjectCodec.decode(read(in));
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid project: " + e.getMessage(), e);
        }
    }

    public void save(Project project) throws IOException {
        synchronized (FILE_LOCK) {
            saveLocked(project);
        }
    }

    private void saveLocked(Project project) throws IOException {
        byte[] bytes = ProjectCodec.encode(project).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IOException("Project exceeds 8 MiB limit");
        AtomicFile target = file(project.id);
        FileOutputStream out = null;
        try {
            out = target.startWrite();
            out.write(bytes);
            target.finishWrite(out);
        } catch (IOException e) {
            if (out != null) target.failWrite(out);
            throw e;
        }
    }

    public List<Project> list() throws IOException {
        synchronized (FILE_LOCK) {
            return listLocked();
        }
    }

    private List<Project> listLocked() throws IOException {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".pcb.json"));
        if (files == null) throw new IOException("Cannot list projects");
        List<Project> result = new ArrayList<>();
        // A corrupt file remains on disk; it never prevents opening other projects.
        for (File f : files) {
            try {
                result.add(load(f.getName().substring(0, f.getName().length() - 9)));
            } catch (IOException ignored) {
            }
        }
        result.sort((a, b) -> Long.compare(b.modified, a.modified));
        return result;
    }

    public List<Summary> listSummaries() throws IOException {
        synchronized (FILE_LOCK) {
            return summariesLocked();
        }
    }

    private List<Summary> summariesLocked() throws IOException {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".pcb.json"));
        if (files == null) throw new IOException("Cannot list projects");
        List<Summary> result = new ArrayList<>();
        for (File candidate : files)
            try {
                result.add(
                        new Summary(
                                load(
                                        candidate
                                                .getName()
                                                .substring(0, candidate.getName().length() - 9))));
            } catch (IOException ignored) {
            }
        result.sort((a, b) -> Long.compare(b.modified, a.modified));
        return result;
    }

    /** Delete all AtomicFile versions only after the product's explicit delete action. */
    public void delete(String id) throws IOException {
        synchronized (FILE_LOCK) {
            deleteLocked(id);
        }
    }

    private void deleteLocked(String id) throws IOException {
        AtomicFile target = file(id);
        target.delete();
        if (target.getBaseFile().exists()) throw new IOException("Cannot delete project");
    }

    /** Bounded UTF-8 input; malformed bytes fail instead of silently changing document text. */
    public static String read(InputStream in) throws IOException {
        if (in == null) throw new IOException("Document provider returned no stream");
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int count;
        while ((count = in.read(chunk)) != -1) {
            if (buffer.size() + count > MAX_BYTES)
                throw new IOException("Document exceeds 8 MiB limit");
            buffer.write(chunk, 0, count);
        }
        return StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(buffer.toByteArray()))
                .toString();
    }
}
