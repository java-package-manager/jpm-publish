package dev.jpm.publish;

import dev.jpm.api.json.Jsonc;
import dev.jpm.api.model.Classpaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The project as jpm's protocol describes it (project/load and project/classpaths), with the settings from
 * {@value #FILE} in the project's folder and in each module's.
 */
record Project(Path dir, String name, boolean workspace, Map<String, Object> settings, List<Module> modules) {

    static final String FILE = "jpm-publish.jsonc";

    record Dependency(String key, String kind, String scope, String spec, String resolved, String group,
                      String artifact, String classifier, String version, boolean runtimeOnly, List<String> exclude,
                      boolean api) {
    }

    record Module(String name, String group, String version, Path dir, String visibility, String description,
                  String license, String url, List<Path> sourceDirs, List<Path> resourceDirs, Path jar, Path javaHome,
                  Integer release,
                  List<Dependency> dependencies, Map<String, Object> settings, List<Path> compileClasspath,
                  List<String> compileModuleOptions, boolean ownSettings) {

        boolean snapshot() {
            return version.endsWith("-SNAPSHOT");
        }

        /**
         * The artifact id it is published with: "name" in its settings, else the module's name.
         */
        String artifactId() {
            String own = coordinate("name");
            return own != null ? own : name;
        }

        /**
         * The group id it is published with: "group" in its settings, else the module's group; null without either.
         */
        String groupId() {
            String own = coordinate("group");
            return own != null ? own : group;
        }

        private String coordinate(String key) {
            Object value = settings.get(key);
            if (value == null) return null;
            if (!(value instanceof String s) || !s.matches("[A-Za-z0-9_-]+(\\.[A-Za-z0-9_-]+)*"))
                throw new PublishException(name + ": \"" + key + "\" in " + FILE + " must be a Maven "
                        + (key.equals("name") ? "artifact" : "group") + " id, such as \""
                        + (key.equals("name") ? "my-lib" : "com.example") + "\"");
            return s;
        }

        /**
         * Whether "javadoc" in its settings asks for a javadoc jar (an object does); null when it is not set.
         */
        Boolean javadoc() {
            Object value = settings.get("javadoc");
            if (value == null || value instanceof Boolean) return (Boolean) value;
            if (!(value instanceof Map))
                throw new PublishException(name + ": \"javadoc\" in " + FILE + " must be true, false or an object");
            for (String key : map(value).keySet()) {
                if (!key.equals("tags"))
                    throw new PublishException(name + ": unknown key \"" + key + "\" in \"javadoc\" in " + FILE
                            + "; it takes \"tags\" (\"javadoc\": false turns javadoc off)");
            }
            return true;
        }

        /**
         * The custom block tags for javadoc, each as its {@code -tag} option takes it ({@code name:placement:title}).
         */
        List<String> javadocTags() {
            javadoc();
            Object tags = map(settings.get("javadoc")).get("tags");
            if (tags == null) return List.of();
            if (!(tags instanceof Map))
                throw new PublishException(name + ": \"tags\" in \"javadoc\" in " + FILE + " must be an object");
            List<String> options = new ArrayList<>();
            for (Map.Entry<String, Object> e : map(tags).entrySet()) {
                if (!e.getKey().matches("[A-Za-z][A-Za-z0-9_.-]*") || !(e.getValue() instanceof String s)
                        || !s.matches("[A-Za-z]+:[^\\r\\n]*\\S[^\\r\\n]*"))
                    throw new PublishException(name + ": javadoc tag \"" + e.getKey() + "\" in " + FILE
                            + " must be a tag name with \"placement:title\", such as \"apiNote\": \"a:API Note:\"");
                options.add(e.getKey() + ":" + s);
            }
            return options;
        }

        String coordinates() {
            return groupId() + ":" + artifactId() + ":" + version;
        }
    }

    static Project from(dev.jpm.api.model.Project p, Map<String, Classpaths> classpaths) {
        return from(p, classpaths, Project::settings);
    }

    static Project from(dev.jpm.api.model.Project p, Map<String, Classpaths> classpaths,
                        Function<Path, Map<String, Object>> settingsIn) {
        Map<String, Object> rootSettings = settingsIn.apply(p.dir());
        List<Module> modules = new ArrayList<>();
        for (dev.jpm.api.model.Module m : p.modules()) {
            List<Dependency> deps = new ArrayList<>();
            for (dev.jpm.api.model.Dependency d : m.dependencies()) {
                String version = null, group = d.group(), artifact = d.artifact();
                if (d.kind().equals("workspace")) {
                    dev.jpm.api.model.Module sib = p.module(d.module());
                    if (sib != null) {
                        version = sib.version();
                        group = sib.group();
                        artifact = sib.name();
                    }
                }
                deps.add(new Dependency(d.key(), d.kind(), d.scope(), d.spec(), d.resolved(), group, artifact, d.classifier(), version,
                        d.runtimeOnly(), d.exclude(), d.api()));
            }
            Map<String, Object> settings = new LinkedHashMap<>(rootSettings);
            if (!m.dir().equals(p.dir())) settings.remove("name");
            Map<String, Object> own = m.dir().equals(p.dir()) ? Map.of() : settingsIn.apply(m.dir());
            settings.putAll(own);
            if (own.containsKey("javadoc"))
                settings.put("javadoc", inheritJavadoc(rootSettings.get("javadoc"), own.get("javadoc")));
            List<Path> cp = new ArrayList<>();
            Classpaths c = classpaths.get(m.name());
            if (c != null) {
                for (dev.jpm.api.model.Package pkg : c.compile()) {
                    if (pkg.classes() != null) cp.add(pkg.classes());
                    cp.addAll(pkg.jars());
                }
            }
            List<String> moduleOptions = m.modulePath() == null ? null : m.modulePath().options();
            modules.add(new Module(m.name(), m.group(), m.version(), m.dir(), m.visibility(), m.description(), m.license(), m.url(),
                    List.copyOf(m.folders().sources()), List.copyOf(m.folders().resources()), m.jar(), m.jdk().home(), m.jdk().release(), deps,
                    settings, cp, moduleOptions, !own.isEmpty()));
        }
        return new Project(p.dir(), p.name(), p.workspace(), rootSettings, modules);
    }

    /**
     * A module's "javadoc" with what it inherits from the root's: true takes the root's object, an object adds to it
     * (the module's tags win), and anything else, such as false, replaces it.
     */
    private static Object inheritJavadoc(Object root, Object own) {
        if (!(root instanceof Map)) return own;
        if (Boolean.TRUE.equals(own)) return root;
        if (!(own instanceof Map)) return own;
        Map<String, Object> merged = new LinkedHashMap<>(map(root));
        merged.putAll(map(own));
        Object rootTags = map(root).get("tags"), ownTags = map(own).get("tags");
        if (rootTags instanceof Map && ownTags instanceof Map) {
            Map<String, Object> tags = new LinkedHashMap<>(map(rootTags));
            tags.putAll(map(ownTags));
            merged.put("tags", tags);
        }
        return merged;
    }

    /**
     * The settings in {@value #FILE} in a folder; none when it has no such file.
     */
    static Map<String, Object> settings(Path dir) {
        Path file = dir.resolve(FILE);
        if (!Files.isRegularFile(file)) return Map.of();
        Object value;
        try {
            value = Jsonc.parse(Files.readString(file));
        } catch (IOException e) {
            throw new PublishException("Cannot read " + file + ": " + e.getMessage());
        } catch (Jsonc.ParseException e) {
            throw new PublishException(file + ": " + e.getMessage());
        }
        if (!(value instanceof Map)) throw new PublishException(file + ": must be an object");
        return map(value);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : Map.of();
    }

    /**
     * A module's dependency on another module of this workspace, by name.
     */
    Module module(String name) {
        for (Module m : modules) if (m.name().equals(name)) return m;
        return null;
    }
}
