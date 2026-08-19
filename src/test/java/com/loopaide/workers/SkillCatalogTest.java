package com.loopaide.workers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkillCatalogTest {
  @Test
  void cursorScansCwdAndUserHomeRoots(@TempDir Path tmp) throws Exception {
    Path cwd = tmp.resolve("ws");
    Path home = tmp.resolve("home");
    writeSkill(cwd.resolve(".cursor/skills/demo"), "demo", "workspace demo");
    writeSkill(cwd.resolve(".agents/skills/agent"), "agent", "cwd agents");
    writeSkill(cwd.resolve(".claude/skills/claude"), "claude", "cwd claude");
    writeSkill(cwd.resolve(".codex/skills/codex"), "codex-ws", "cwd codex");
    writeSkill(home.resolve(".cursor/skills/user-cursor"), "user-cursor", "user cursor");
    writeSkill(home.resolve(".agents/skills/user-agent"), "user-agent", "user agents");
    writeSkill(home.resolve(".claude/skills/user-claude"), "user-claude", "user claude");
    writeSkill(home.resolve(".codex/skills/user-codex"), "user-codex", "user codex");
    writeSkill(home.resolve(".cursor/skills-cursor/hidden"), "hidden-cursor", "must not appear");

    List<SkillCatalog.SkillInfo> skills = new SkillCatalog(home).list("cursor", cwd);

    assertTrue(names(skills).containsAll(List.of(
        "demo", "agent", "claude", "codex-ws", "user-cursor", "user-agent", "user-claude", "user-codex")));
    assertFalse(names(skills).contains("hidden-cursor"));
    assertEquals("workspace", byName(skills, "demo").scope());
    assertEquals("user", byName(skills, "user-cursor").scope());
    assertEquals("cursor", byName(skills, "demo").agentKind());
  }

  @Test
  void cliCursorIsTreatedAsCursor(@TempDir Path tmp) throws Exception {
    Path cwd = tmp.resolve("ws");
    Path home = tmp.resolve("home");
    writeSkill(cwd.resolve(".claude/skills/only-cursor"), "only-cursor", "claude root");

    List<SkillCatalog.SkillInfo> skills = new SkillCatalog(home).list("CLI-CURSOR", cwd);

    assertTrue(names(skills).contains("only-cursor"));
    assertTrue(names(skills).contains("loopaide"));
  }

  @Test
  void discoversNestedSkillMdAndFrontmatter(@TempDir Path tmp) throws Exception {
    Path cwd = tmp.resolve("ws");
    Path home = tmp.resolve("home");
    Path file =
        writeSkill(
            cwd.resolve(".cursor/skills/nested/deep"),
            "deep-skill",
            "from frontmatter",
            "body text");

    List<SkillCatalog.SkillInfo> skills = new SkillCatalog(home).list("cursor", cwd);

    SkillCatalog.SkillInfo skill = byName(skills, "deep-skill");
    assertEquals("from frontmatter", skill.description());
    assertEquals(file.toRealPath().toString(), skill.sourcePath());
    assertEquals(file.toRealPath().getParent().toString(), skill.sourceDir());
    assertFalse(skill.id().isBlank());
    assertTrue(skill.id().matches("[0-9a-f]{64}"));
  }

  @Test
  void dedupsByRealPath(@TempDir Path tmp) throws Exception {
    Path cwd = tmp.resolve("ws");
    Path home = tmp.resolve("home");
    Path realDir = cwd.resolve("real-skill");
    Path file = writeSkill(realDir, "shared", "same file");
    Path cursorDir = cwd.resolve(".cursor/skills/via-cursor");
    Path agentsDir = cwd.resolve(".agents/skills/via-agents");
    Files.createDirectories(cursorDir);
    Files.createDirectories(agentsDir);
    Files.createSymbolicLink(cursorDir.resolve("SKILL.md"), file.toRealPath());
    Files.createSymbolicLink(agentsDir.resolve("SKILL.md"), file.toRealPath());

    List<SkillCatalog.SkillInfo> skills = new SkillCatalog(home).list("cursor", cwd);

    assertEquals(1, skills.stream().filter(s -> "shared".equals(s.name())).count());
    assertFalse(byName(skills, "shared").conflict());
  }

  @Test
  void duplicateNamesAreConflicted(@TempDir Path tmp) throws Exception {
    Path cwd = tmp.resolve("ws");
    Path home = tmp.resolve("home");
    writeSkill(cwd.resolve(".cursor/skills/one"), "dup", "first");
    writeSkill(cwd.resolve(".agents/skills/two"), "dup", "second");

    List<SkillCatalog.SkillInfo> skills = new SkillCatalog(home).list("cursor", cwd);

    List<SkillCatalog.SkillInfo> dups = skills.stream().filter(s -> "dup".equals(s.name())).toList();
    assertEquals(2, dups.size());
    assertTrue(dups.stream().allMatch(SkillCatalog.SkillInfo::conflict));
  }

  @Test
  void alwaysIncludesBundledLoopaideSkill(@TempDir Path tmp) throws Exception {
    Path cwd = tmp.resolve("ws");
    Path home = tmp.resolve("home");
    Files.createDirectories(cwd);

    List<SkillCatalog.SkillInfo> cursor = new SkillCatalog(home).list("cursor", cwd);
    List<SkillCatalog.SkillInfo> codex = new SkillCatalog(home).list("codex", cwd);

    SkillCatalog.SkillInfo skill = byName(cursor, "loopaide");
    assertEquals("system", skill.scope());
    assertTrue(skill.sourcePath().startsWith("classpath:"));
    assertFalse(skill.description().isBlank());
    assertEquals("loopaide", byName(codex, "loopaide").name());
    assertFalse(skill.conflict());
  }

  @Test
  void doesNotScanSkillsCursor(@TempDir Path tmp) throws Exception {
    Path cwd = tmp.resolve("ws");
    Path home = tmp.resolve("home");
    writeSkill(home.resolve(".cursor/skills-cursor/bundled"), "cursor-bundled", "skip me");
    writeSkill(cwd.resolve(".cursor/skills-cursor/ws"), "ws-bundled", "skip me too");

    List<SkillCatalog.SkillInfo> skills = new SkillCatalog(home).list("cursor", cwd);

    assertTrue(names(skills).contains("loopaide"));
    assertFalse(names(skills).contains("cursor-bundled"));
    assertFalse(names(skills).contains("ws-bundled"));
  }

  @Test
  void cursorIncludesOpsxCommandsFromDotCursorCommands(@TempDir Path tmp) throws Exception {
    Path cwd = tmp.resolve("ws");
    Path home = tmp.resolve("home");
    Files.createDirectories(cwd.resolve(".cursor/commands"));
    Files.createDirectories(home.resolve(".cursor/commands"));
    Files.writeString(
        cwd.resolve(".cursor/commands/opsx-propose.md"),
        """
        ---
        name: /opsx-propose
        description: Propose a new change
        ---
        create the change
        """);
    Files.writeString(
        home.resolve(".cursor/commands/opsx-apply.md"),
        """
        ---
        name: /opsx-apply
        description: Implement tasks
        ---
        apply it
        """);

    List<SkillCatalog.SkillInfo> skills = new SkillCatalog(home).list("cursor", cwd);

    assertTrue(names(skills).contains("opsx-propose"));
    assertTrue(names(skills).contains("opsx-apply"));
    assertEquals("Propose a new change", byName(skills, "opsx-propose").description());
    assertEquals("workspace", byName(skills, "opsx-propose").scope());
    assertEquals("user", byName(skills, "opsx-apply").scope());
    assertFalse(names(skills).contains("/opsx-propose"));
  }

  @Test
  void commandFileWithoutNameUsesFilenameStem(@TempDir Path tmp) throws Exception {
    Path cwd = tmp.resolve("ws");
    Path home = tmp.resolve("home");
    Files.createDirectories(cwd.resolve(".cursor/commands"));
    Files.writeString(
        cwd.resolve(".cursor/commands/opsx-explore.md"),
        """
        ---
        description: Enter explore mode
        ---
        think
        """);

    List<SkillCatalog.SkillInfo> skills = new SkillCatalog(home).list("cursor", cwd);

    assertTrue(names(skills).contains("opsx-explore"));
    assertTrue(names(skills).contains("loopaide"));
  }

  @Test
  void codexDoesNotScanCursorCommands(@TempDir Path tmp) throws Exception {
    Path cwd = tmp.resolve("ws");
    Path home = tmp.resolve("home");
    Files.createDirectories(cwd.resolve(".cursor/commands"));
    Files.writeString(
        cwd.resolve(".cursor/commands/opsx-propose.md"),
        """
        ---
        name: /opsx-propose
        description: Propose a new change
        ---
        create the change
        """);

    List<SkillCatalog.SkillInfo> skills = new SkillCatalog(home).list("codex", cwd);

    assertEquals(List.of("loopaide"), names(skills));
  }

  @Test
  void cursorDoesNotWalkToRepoRoot(@TempDir Path tmp) throws Exception {
    Path repo = tmp.resolve("repo");
    Path nested = repo.resolve("nested");
    Path home = tmp.resolve("home");
    gitInit(repo);
    writeSkill(repo.resolve(".agents/skills/root-only"), "root-only", "repo root");
    writeSkill(nested.resolve(".cursor/skills/nested-only"), "nested-only", "cwd");

    List<SkillCatalog.SkillInfo> skills = new SkillCatalog(home).list("cursor", nested);

    assertTrue(names(skills).contains("nested-only"));
    assertTrue(names(skills).contains("loopaide"));
    assertFalse(names(skills).contains("root-only"));
  }

  @Test
  void codexWalksFromRepoRootThroughCwd(@TempDir Path tmp) throws Exception {
    Path repo = tmp.resolve("repo");
    Path nested = repo.resolve("pkg");
    Path home = tmp.resolve("home");
    gitInit(repo);
    writeSkill(repo.resolve(".agents/skills/root-skill"), "root-skill", "from git root");
    writeSkill(nested.resolve(".codex/skills/nested-skill"), "nested-skill", "from cwd");
    writeSkill(nested.resolve(".cursor/skills/cursor-only"), "cursor-only", "cursor root");
    writeSkill(nested.resolve(".claude/skills/claude-only"), "claude-only", "claude root");
    writeSkill(home.resolve(".cursor/skills/user-cursor"), "user-cursor", "cursor user");
    writeSkill(home.resolve(".agents/skills/user-agent"), "user-agent", "codex user");

    List<SkillCatalog.SkillInfo> skills = new SkillCatalog(home).list("cli-codex", nested);

    assertTrue(names(skills).containsAll(List.of("root-skill", "nested-skill", "user-agent")));
    assertFalse(names(skills).contains("cursor-only"));
    assertFalse(names(skills).contains("claude-only"));
    assertFalse(names(skills).contains("user-cursor"));
    assertEquals("workspace", byName(skills, "root-skill").scope());
    assertEquals("codex", byName(skills, "root-skill").agentKind());
  }

  @Test
  void codexIncludesSystemSkillsWhenCodexHomeSet(@TempDir Path tmp) throws Exception {
    Path cwd = tmp.resolve("ws");
    Path home = tmp.resolve("home");
    Path codexHome = tmp.resolve("codex-home");
    Files.createDirectories(cwd);
    writeSkill(codexHome.resolve("skills/.system/bundled"), "sys-skill", "bundled");
    writeSkill(codexHome.resolve("skills/user-legacy"), "legacy", "codex home");

    List<SkillCatalog.SkillInfo> skills = new SkillCatalog(home, codexHome).list("codex", cwd);

    assertEquals("system", byName(skills, "sys-skill").scope());
    assertEquals("user", byName(skills, "legacy").scope());
  }

  private static List<String> names(List<SkillCatalog.SkillInfo> skills) {
    return skills.stream().map(SkillCatalog.SkillInfo::name).sorted().toList();
  }

  private static SkillCatalog.SkillInfo byName(List<SkillCatalog.SkillInfo> skills, String name) {
    return skills.stream().filter(s -> name.equals(s.name())).findFirst().orElseThrow();
  }

  private static Path writeSkill(Path dir, String name, String description) throws Exception {
    return writeSkill(dir, name, description, "instructions for " + name + "\n");
  }

  private static Path writeSkill(Path dir, String name, String description, String body) throws Exception {
    Files.createDirectories(dir);
    Path file = dir.resolve("SKILL.md");
    Files.writeString(
        file, "---\nname: " + name + "\ndescription: " + description + "\n---\n" + body);
    return file;
  }

  private static void gitInit(Path repo) throws Exception {
    Files.createDirectories(repo);
    Process p =
        new ProcessBuilder("git", "init", "--initial-branch=main")
            .directory(repo.toFile())
            .redirectErrorStream(true)
            .start();
    p.getInputStream().readAllBytes();
    if (p.waitFor() != 0) {
      throw new IllegalStateException("git init failed");
    }
  }
}
