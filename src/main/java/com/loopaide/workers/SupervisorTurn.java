package com.loopaide.workers;

import java.util.List;

public record SupervisorTurn(
    String goal,
    List<TaskSpec> tasks,
    List<ContinueSpec> continues,
    String notes,
    String assistantText,
    List<Criterion> criteria,
    String design,
    String verify,
    String decisions,
    String exit) {

  public SupervisorTurn(
      String goal, List<TaskSpec> tasks, List<ContinueSpec> continues, String notes, String assistantText) {
    this(goal, tasks, continues, notes, assistantText, List.of(), "", "", "", "");
  }

  public SupervisorTurn(
      String goal,
      List<TaskSpec> tasks,
      List<ContinueSpec> continues,
      String notes,
      String assistantText,
      List<Criterion> criteria,
      String design) {
    this(goal, tasks, continues, notes, assistantText, criteria, design, "", "", "");
  }

  public SupervisorTurn {
    if (criteria == null) {
      criteria = List.of();
    }
    if (design == null) {
      design = "";
    }
    if (verify == null) {
      verify = "";
    }
    if (decisions == null) {
      decisions = "";
    }
    if (exit == null) {
      exit = "";
    }
  }

  public record TaskSpec(String id, String title, String assignee, String prompt, List<String> dependsOn, String stage) {
    public TaskSpec {
      if (stage == null || stage.isBlank()) {
        stage = "f4";
      }
    }

    public TaskSpec(String id, String title, String assignee, String prompt, List<String> dependsOn) {
      this(id, title, assignee, prompt, dependsOn, "f4");
    }
  }

  public record Criterion(String id, String text, String cite) {
    public Criterion {
      if (cite == null) {
        cite = "";
      }
    }
  }

  public record ContinueSpec(String taskId, String prompt) {}
}
