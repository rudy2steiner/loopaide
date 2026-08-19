package com.loopaide.workers;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SkillPrompt {
  public static final int MAX_SKILLS = 3;
  public static final int MAX_SKILL_CHARS = 32_000;
  public static final int MAX_COMBINED_CHARS = 64_000;
  static final String CLASSPATH_PREFIX = "classpath:";
  private static final Pattern TOKEN = Pattern.compile("(?:^|(?<=\\s))/([A-Za-z0-9_-]+)");

  public record Result(String historyText, String agentText) {}

  private SkillPrompt() {}

  public static Result expand(
      String original, List<String> skillIds, List<SkillCatalog.SkillInfo> catalog) {
    String text = original == null ? "" : original;
    List<String> ids = skillIds == null ? List.of() : skillIds;
    List<SkillCatalog.SkillInfo> skills = catalog == null ? List.of() : catalog;

    Map<String, SkillCatalog.SkillInfo> byId = new LinkedHashMap<>();
    Map<String, List<SkillCatalog.SkillInfo>> byName = new LinkedHashMap<>();
    for (SkillCatalog.SkillInfo skill : skills) {
      byId.put(skill.id(), skill);
      byName.computeIfAbsent(skill.name(), k -> new ArrayList<>()).add(skill);
    }

    LinkedHashMap<String, SkillCatalog.SkillInfo> selected = new LinkedHashMap<>();
    for (String raw : ids) {
      if (raw == null || raw.isBlank()) {
        continue;
      }
      String id = raw.trim();
      if (looksLikePath(id)) {
        throw new IllegalArgumentException("不允许使用文件路径作为 skill id");
      }
      SkillCatalog.SkillInfo skill = byId.get(id);
      if (skill == null) {
        throw new IllegalArgumentException("未知 skill：" + id);
      }
      if (skill.conflict()) {
        throw new IllegalArgumentException("skill「" + skill.name() + "」存在冲突，无法调用");
      }
      selected.putIfAbsent(skill.id(), skill);
    }

    Matcher matcher = TOKEN.matcher(text);
    while (matcher.find()) {
      String name = matcher.group(1);
      List<SkillCatalog.SkillInfo> matches = byName.getOrDefault(name, List.of());
      if (matches.isEmpty()) {
        continue;
      }
      if (matches.size() > 1 || matches.getFirst().conflict()) {
        throw new IllegalArgumentException("skill「" + name + "」存在冲突，无法调用");
      }
      SkillCatalog.SkillInfo skill = matches.getFirst();
      selected.putIfAbsent(skill.id(), skill);
    }

    if (selected.size() > MAX_SKILLS) {
      throw new IllegalArgumentException("每条消息最多选择 3 个 skill");
    }
    if (selected.isEmpty()) {
      return new Result(text, text);
    }

    StringBuilder blocks = new StringBuilder();
    int combined = 0;
    for (SkillCatalog.SkillInfo skill : selected.values()) {
      String body = readSkill(skill);
      if (body.length() > MAX_SKILL_CHARS) {
        throw new IllegalArgumentException("skill「" + skill.name() + "」超过 32000 字符，无法注入");
      }
      combined += body.length();
      if (combined > MAX_COMBINED_CHARS) {
        throw new IllegalArgumentException("注入的 skill 合计超过 64000 字符，无法注入");
      }
      if (!blocks.isEmpty()) {
        blocks.append("\n\n");
      }
      blocks.append("# Selected skill: ").append(skill.name()).append('\n');
      blocks.append("Source directory: ").append(skill.sourceDir()).append("\n\n");
      blocks.append("<skill>\n").append(body);
      if (!body.endsWith("\n")) {
        blocks.append('\n');
      }
      blocks.append("</skill>");
    }
    String stripped = stripRecognized(text, selected.values());
    String agent = stripped.isEmpty() ? blocks.toString() : blocks + "\n\n" + stripped;
    return new Result(text, agent);
  }

  private static String readSkill(SkillCatalog.SkillInfo skill) {
    String path = skill.sourcePath();
    if (path != null && path.startsWith(CLASSPATH_PREFIX)) {
      String resource = path.substring(CLASSPATH_PREFIX.length());
      if (!resource.startsWith("/")) {
        resource = "/" + resource;
      }
      try (InputStream in = SkillPrompt.class.getResourceAsStream(resource)) {
        if (in == null) {
          throw new IllegalArgumentException("无法读取 skill「" + skill.name() + "」");
        }
        return new String(in.readAllBytes(), StandardCharsets.UTF_8);
      } catch (IOException e) {
        throw new IllegalArgumentException("无法读取 skill「" + skill.name() + "」");
      }
    }
    try {
      return Files.readString(Path.of(path));
    } catch (IOException e) {
      throw new IllegalArgumentException("无法读取 skill「" + skill.name() + "」");
    }
  }

  static boolean looksLikePath(String id) {
    return id.contains("/") || id.contains("\\") || id.contains("..") || id.startsWith(".");
  }

  private static String stripRecognized(String text, Collection<SkillCatalog.SkillInfo> selected) {
    String out = text;
    for (SkillCatalog.SkillInfo skill : selected) {
      Pattern token =
          Pattern.compile("(?:^|(?<=\\s))/" + Pattern.quote(skill.name()) + "(?=\\s|$)");
      out = token.matcher(out).replaceAll(" ");
    }
    return out.replaceAll("[ \\t]{2,}", " ").replaceAll(" *\\n+ *", "\n").trim();
  }
}
