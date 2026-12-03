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
