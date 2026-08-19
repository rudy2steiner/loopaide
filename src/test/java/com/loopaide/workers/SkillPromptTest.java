package com.loopaide.workers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkillPromptTest {
  @Test
  void expandsTypedNameAndPreservesOriginal(@TempDir Path tmp) throws Exception {
    SkillCatalog.SkillInfo skill = skill(tmp, "demo", "demo body\n");
    String original = "/demo 帮我写测试";

    SkillPrompt.Result result = SkillPrompt.expand(original, List.of(), List.of(skill));

    assertEquals(original, result.historyText());
    assertTrue(result.agentText().startsWith("# Selected skill: demo\n"));
    assertTrue(result.agentText().contains("Source directory: " + skill.sourceDir()));
    assertTrue(result.agentText().contains("<skill>\n---\nname: demo\n"));
    assertTrue(result.agentText().contains("demo body\n"));
    assertTrue(result.agentText().contains("</skill>"));
    assertTrue(result.agentText().contains("帮我写测试"));
    assertFalse(afterSkill(result.agentText()).contains("/demo"));
  }

  @Test
  void submittedIdsInjectWithoutLeavingSlashTokens(@TempDir Path tmp) throws Exception {
    SkillCatalog.SkillInfo skill = skill(tmp, "tdd", "use tdd\n");

    SkillPrompt.Result result = SkillPrompt.expand("请继续", List.of(skill.id()), List.of(skill));

    assertEquals("请继续", result.historyText());
    assertTrue(result.agentText().contains("# Selected skill: tdd"));
    assertTrue(result.agentText().contains("请继续"));
    assertFalse(afterSkill(result.agentText()).contains("/tdd"));
    assertFalse(result.agentText().contains("$tdd"));
  }

  @Test
  void unknownSlashStaysOrdinaryText(@TempDir Path tmp) throws Exception {
    SkillCatalog.SkillInfo skill = skill(tmp, "demo", "body\n");
    String original = "see /not-a-skill please";

    SkillPrompt.Result result = SkillPrompt.expand(original, List.of(), List.of(skill));

    assertEquals(original, result.historyText());
    assertEquals(original, result.agentText());
  }

  @Test
  void unknownIdIsChineseError(@TempDir Path tmp) throws Exception {
    SkillCatalog.SkillInfo skill = skill(tmp, "demo", "body\n");

    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> SkillPrompt.expand("hi", List.of("deadbeef"), List.of(skill)));
    assertTrue(ex.getMessage().matches(".*[\\u4e00-\\u9fff].*"));
    assertTrue(ex.getMessage().contains("deadbeef"));
  }

  @Test
  void filesystemPathIdsAreRejected(@TempDir Path tmp) throws Exception {
    SkillCatalog.SkillInfo skill = skill(tmp, "demo", "body\n");

    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> SkillPrompt.expand("hi", List.of(skill.sourcePath()), List.of(skill)));
    assertTrue(ex.getMessage().matches(".*[\\u4e00-\\u9fff].*"));
    assertTrue(ex.getMessage().contains("路径") || ex.getMessage().contains("文件"));
  }

  @Test
  void conflictedNameCannotBeInvoked(@TempDir Path tmp) throws Exception {
    SkillCatalog.SkillInfo a = skill(tmp.resolve("a"), "dup", "a\n", true);
    SkillCatalog.SkillInfo b = skill(tmp.resolve("b"), "dup", "b\n", true);

    IllegalArgumentException typed =
        assertThrows(
            IllegalArgumentException.class,
            () -> SkillPrompt.expand("/dup 继续", List.of(), List.of(a, b)));
    assertTrue(typed.getMessage().matches(".*[\\u4e00-\\u9fff].*"));
    assertTrue(typed.getMessage().contains("冲突"));

    IllegalArgumentException byId =
        assertThrows(
            IllegalArgumentException.class,
            () -> SkillPrompt.expand("继续", List.of(a.id()), List.of(a, b)));
    assertTrue(byId.getMessage().matches(".*[\\u4e00-\\u9fff].*"));
    assertTrue(byId.getMessage().contains("冲突"));
  }

  @Test
  void rejectsMoreThanThreeSkills(@TempDir Path tmp) throws Exception {
    SkillCatalog.SkillInfo a = skill(tmp.resolve("a"), "a", "a\n");
    SkillCatalog.SkillInfo b = skill(tmp.resolve("b"), "b", "b\n");
    SkillCatalog.SkillInfo c = skill(tmp.resolve("c"), "c", "c\n");
    SkillCatalog.SkillInfo d = skill(tmp.resolve("d"), "d", "d\n");

    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> SkillPrompt.expand("/a /b /c /d 做完", List.of(), List.of(a, b, c, d)));
    assertTrue(ex.getMessage().matches(".*[\\u4e00-\\u9fff].*"));
    assertTrue(ex.getMessage().contains("3"));
  }

  @Test
  void rejectsOversizedSkillFile(@TempDir Path tmp) throws Exception {
    SkillCatalog.SkillInfo skill = skill(tmp, "big", "x".repeat(32_001));

    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> SkillPrompt.expand("/big go", List.of(), List.of(skill)));
    assertTrue(ex.getMessage().matches(".*[\\u4e00-\\u9fff].*"));
    assertFalse(ex.getMessage().contains("xxxx"));
  }

  @Test
  void rejectsCombinedSkillTextOverLimit(@TempDir Path tmp) throws Exception {
    String chunk = "y".repeat(22_000);
    SkillCatalog.SkillInfo a = skill(tmp.resolve("a"), "a", chunk);
    SkillCatalog.SkillInfo b = skill(tmp.resolve("b"), "b", chunk);
    SkillCatalog.SkillInfo c = skill(tmp.resolve("c"), "c", chunk);

    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> SkillPrompt.expand("/a /b /c", List.of(), List.of(a, b, c)));
    assertTrue(ex.getMessage().matches(".*[\\u4e00-\\u9fff].*"));
  }

  @Test
  void expandsClasspathBundledSkillWithoutCopyingPromptIntoHistory() {
    SkillCatalog.SkillInfo skill =
        new SkillCatalog.SkillInfo(
            "bundled-loopaide",
            "loopaide",
            "Loop Aide 主 agent 规则",
            "cursor",
            "classpath:/skills/loopaide/SKILL.md",
            "classpath:/skills/loopaide",
            "system",
            false);

    SkillPrompt.Result result = SkillPrompt.expand("/loopaide 拆任务", List.of(), List.of(skill));

    assertEquals("/loopaide 拆任务", result.historyText());
    assertTrue(result.agentText().contains("# Selected skill: loopaide"));
    assertTrue(result.agentText().contains("你是 Loop Aide 的主 agent"));
    assertTrue(result.agentText().contains("拆任务"));
    assertFalse(afterSkill(result.agentText()).contains("/loopaide"));
  }

  @Test
  void passesThroughWhenNoSkills(@TempDir Path tmp) throws Exception {
    SkillCatalog.SkillInfo skill = skill(tmp, "demo", "body\n");
    String original = "普通一句话";

    SkillPrompt.Result result = SkillPrompt.expand(original, List.of(), List.of(skill));

    assertEquals(original, result.historyText());
    assertEquals(original, result.agentText());
  }

  private static String afterSkill(String agentText) {
    int i = agentText.lastIndexOf("</skill>");
    return i < 0 ? agentText : agentText.substring(i);
  }

  private static SkillCatalog.SkillInfo skill(Path dir, String name, String body) throws Exception {
    return skill(dir, name, body, false);
  }

  private static SkillCatalog.SkillInfo skill(Path dir, String name, String body, boolean conflict)
      throws Exception {
    Path skillDir = dir.resolve(name);
    Files.createDirectories(skillDir);
    Path file = skillDir.resolve("SKILL.md");
    String text = "---\nname: " + name + "\ndescription: " + name + " skill\n---\n" + body;
    Files.writeString(file, text);
    Path real = file.toRealPath();
    String id = name + "-" + Integer.toHexString(real.hashCode());
    return new SkillCatalog.SkillInfo(
        id,
        name,
        name + " skill",
        "cursor",
        real.toString(),
        real.getParent().toString(),
        "workspace",
        conflict);
  }
}
