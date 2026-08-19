package com.loopaide.workers;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

public final class SkillCatalog {
  public record SkillInfo(
      String id,
      String name,
      String description,
      String agentKind,
      String sourcePath,
      String sourceDir,
      String scope,
      boolean conflict) {
    SkillInfo withConflict(boolean conflict) {
      return new SkillInfo(id, name, description, agentKind, sourcePath, sourceDir, scope, conflict);
    }
  }

  private static final List<String> CURSOR_ROOTS =
      List.of(".cursor/skills", ".agents/skills", ".claude/skills", ".codex/skills");
  private static final String CURSOR_COMMANDS = ".cursor/commands";
  private static final List<String> CODEX_PROJECT_ROOTS = List.of(".agents/skills", ".codex/skills");

  private final Path userHome;
  private final Path codexHome;

  public SkillCatalog(Path userHome) {
    this(userHome, userHome == null ? Path.of(".codex") : userHome.resolve(".codex"));
  }

  public SkillCatalog(Path userHome, Path codexHome) {
    this.userHome = userHome;
    this.codexHome = codexHome;
  }

  public List<SkillInfo> list(String agentKind, Path cwd) {
    String family = family(agentKind);
    Path workspace = cwd == null ? Path.of(".") : cwd.toAbsolutePath().normalize();
    Map<String, SkillInfo> byReal = new LinkedHashMap<>();
    addBundled(byReal, family);
    if ("cursor".equals(family)) {
      scanRels(byReal, family, workspace, CURSOR_ROOTS, "workspace");
      scanCommandRoot(byReal, family, workspace, "workspace");
      scanRels(byReal, family, userHome, CURSOR_ROOTS, "user");
      scanCommandRoot(byReal, family, userHome, "user");
    } else if ("codex".equals(family)) {
      for (Path dir : projectDirs(workspace)) {
        scanRels(byReal, family, dir, CODEX_PROJECT_ROOTS, "workspace");
      }
      if (userHome != null) {
        scanRoot(byReal, family, userHome.resolve(".agents/skills"), "user", false);
      }
      if (codexHome != null) {
        Path skills = codexHome.resolve("skills");
        scanRoot(byReal, family, skills, "user", true);
        scanRoot(byReal, family, skills.resolve(".system"), "system", false);
      }
      scanRoot(byReal, family, Path.of("/etc/codex/skills"), "admin", false);
    }
    return markConflicts(List.copyOf(byReal.values()));
  }

  static String family(String kind) {
    if (kind == null || kind.isBlank()) {
      return "";
    }
    String k = kind.trim().toLowerCase(Locale.ROOT);
    if ("cursor".equals(k) || "cli-cursor".equals(k)) {
      return "cursor";
    }
    if ("codex".equals(k) || "cli-codex".equals(k)) {
      return "codex";
    }
    return k;
  }

  private static void addBundled(Map<String, SkillInfo> out, String agentKind) {
    if (!"cursor".equals(agentKind) && !"codex".equals(agentKind)) {
      return;
    }
    String resource = "/skills/loopaide/SKILL.md";
    String key = "classpath:" + resource;
    if (out.containsKey(key)) {
      return;
    }
    String text;
    try (InputStream in = SkillCatalog.class.getResourceAsStream(resource)) {
      if (in == null) {
        return;
      }
      text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      return;
    }
    Frontmatter fm = parseFrontmatter(text);
    String name = fm.name == null || fm.name.isBlank() ? "loopaide" : fm.name;
    out.put(
        key,
        new SkillInfo(
            sha256(key),
            name,
            fm.description,
            agentKind,
            key,
            "classpath:/skills/loopaide",
            "system",
            false));
  }

  private void scanRels(
      Map<String, SkillInfo> out, String agentKind, Path base, List<String> rels, String scope) {
    if (base == null) {
      return;
    }
    for (String rel : rels) {
      scanRoot(out, agentKind, base.resolve(rel), scope, false);
    }
  }

  private void scanRoot(
      Map<String, SkillInfo> out, String agentKind, Path root, String scope, boolean skipSystem) {
    if (root == null || !Files.isDirectory(root)) {
      return;
    }
    try (Stream<Path> walk = Files.walk(root)) {
      walk.filter(Files::isRegularFile)
          .filter(p -> p.getFileName() != null && "SKILL.md".equals(p.getFileName().toString()))
          .filter(p -> !skipSystem || !hasName(root.relativize(p), ".system"))
          .forEach(p -> add(out, agentKind, p, scope));
    } catch (IOException ignored) {
    }
  }

  private void scanCommandRoot(Map<String, SkillInfo> out, String agentKind, Path base, String scope) {
    if (base == null) {
      return;
    }
    Path root = base.resolve(CURSOR_COMMANDS);
    if (!Files.isDirectory(root)) {
      return;
    }
    try (Stream<Path> list = Files.list(root)) {
      list.filter(Files::isRegularFile)
          .filter(p -> {
            String name = p.getFileName() == null ? "" : p.getFileName().toString();
            return name.endsWith(".md") && !"README.md".equalsIgnoreCase(name);
          })
          .forEach(p -> add(out, agentKind, p, scope));
    } catch (IOException ignored) {
    }
  }

  private static boolean hasName(Path rel, String name) {
    for (Path part : rel) {
      if (name.equals(part.toString())) {
        return true;
      }
    }
    return false;
  }

  private static void add(Map<String, SkillInfo> out, String agentKind, Path file, String scope) {
    Path real;
    try {
      real = file.toRealPath();
    } catch (IOException e) {
      real = file.toAbsolutePath().normalize();
    }
    String key = real.toString();
    if (out.containsKey(key)) {
      return;
    }
    String text;
    try {
      text = Files.readString(real);
    } catch (IOException e) {
      return;
    }
    Frontmatter fm = parseFrontmatter(text);
    Path parent = real.getParent();
    String name = catalogName(real, fm.name);
    if (name.isBlank()) {
      return;
    }
    out.put(
        key,
        new SkillInfo(
            sha256(key),
            name,
            fm.description,
            agentKind,
            key,
            parent == null ? key : parent.toString(),
            scope,
            false));
  }

  static String catalogName(Path file, String frontmatterName) {
    String name = frontmatterName == null ? "" : frontmatterName.trim();
    if (name.startsWith("/")) {
      name = name.substring(1).trim();
    }
    if (!name.isBlank()) {
      return name;
    }
    String filename = file.getFileName() == null ? "" : file.getFileName().toString();
    if ("SKILL.md".equals(filename)) {
      Path parent = file.getParent();
      return parent != null && parent.getFileName() != null ? parent.getFileName().toString() : "";
    }
    if (filename.length() > 3 && filename.toLowerCase(Locale.ROOT).endsWith(".md")) {
      return filename.substring(0, filename.length() - 3);
    }
    return "";
  }

  static Frontmatter parseFrontmatter(String text) {
    String name = "";
    String description = "";
    if (text != null && text.startsWith("\uFEFF")) {
      text = text.substring(1);
    }
    if (text == null || !text.startsWith("---")) {
      return new Frontmatter(name, description);
    }
    int nl = text.indexOf('\n', 3);
    if (nl < 0) {
      return new Frontmatter(name, description);
    }
    int end = text.indexOf("\n---", nl);
    int endCr = text.indexOf("\r\n---", nl);
    if (end < 0 || (endCr >= 0 && endCr < end)) {
      end = endCr;
    }
    if (end < 0) {
      return new Frontmatter(name, description);
    }
    String block = text.substring(nl + 1, end);
    for (String line : block.split("\n")) {
      String raw = line.strip();
      if (raw.startsWith("name:")) {
        name = unquote(raw.substring(5).trim());
      } else if (raw.startsWith("description:")) {
        description = unquote(raw.substring(12).trim());
      }
    }
    return new Frontmatter(name, description);
  }

  private static String unquote(String value) {
    if (value.length() >= 2) {
      char a = value.charAt(0);
      char b = value.charAt(value.length() - 1);
      if ((a == '"' && b == '"') || (a == '\'' && b == '\'')) {
        return value.substring(1, value.length() - 1);
      }
    }
    return value;
  }

  private static List<Path> projectDirs(Path cwd) {
    Path abs = cwd.toAbsolutePath().normalize();
    Path gitRoot = null;
    for (Path cur = abs; cur != null; cur = cur.getParent()) {
      if (Files.exists(cur.resolve(".git"))) {
        gitRoot = cur;
        break;
      }
    }
    if (gitRoot == null) {
      return List.of(abs);
    }
    List<Path> dirs = new ArrayList<>();
    for (Path cur = abs; cur != null; cur = cur.getParent()) {
      dirs.add(cur);
      if (cur.equals(gitRoot)) {
        break;
      }
    }
    return dirs.reversed();
  }

  private static List<SkillInfo> markConflicts(List<SkillInfo> skills) {
    Map<String, Integer> counts = new LinkedHashMap<>();
    for (SkillInfo skill : skills) {
      counts.merge(skill.name(), 1, Integer::sum);
    }
    List<SkillInfo> out = new ArrayList<>(skills.size());
    for (SkillInfo skill : skills) {
      out.add(skill.withConflict(counts.getOrDefault(skill.name(), 0) > 1));
    }
    return List.copyOf(out);
  }

  private static String sha256(String value) {
    try {
      byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
      StringBuilder sb = new StringBuilder(hash.length * 2);
      for (byte b : hash) {
        sb.append(String.format("%02x", b));
      }
      return sb.toString();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  record Frontmatter(String name, String description) {}
}
