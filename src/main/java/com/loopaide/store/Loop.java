package com.loopaide.store;

import java.util.ArrayList;
import java.util.List;

public class Loop {
  private String id;
  private String goal;
  private String workspace = "";
  private String createdAt;
  private String status = "running";
  private String mainKind;
  private String mainAgent;
  private String mainAgentBin;
  private String mainWorkerId = "";
  private String mainCliMode = "";
  private String mainPromptKind = "";
  private String mainControl = "harness";
  private String defaultSubAgent;
  private int maxRunning = 4;
  private String notes = "";
  private int round = 1;
  private List<Stage> stages = Stage.sevenPending();
  private List<Task> tasks = new ArrayList<>();

  public String getId() {
    return id;
  }

  public void setId(String id) {
    this.id = id;
  }

  public String getGoal() {
    return goal;
  }

  public void setGoal(String goal) {
    this.goal = goal;
  }

  public String getWorkspace() {
    return workspace;
  }

  public void setWorkspace(String workspace) {
    this.workspace = workspace == null ? "" : workspace;
  }

  public String getCreatedAt() {
    return createdAt;
  }

  public void setCreatedAt(String createdAt) {
    this.createdAt = createdAt;
  }

  public String getStatus() {
    return status;
  }

  public void setStatus(String status) {
    this.status = status;
  }

  public String getMainKind() {
    return mainKind;
  }

  public void setMainKind(String mainKind) {
    this.mainKind = mainKind;
  }

  public String getMainAgent() {
    return mainAgent;
  }

  public void setMainAgent(String mainAgent) {
    this.mainAgent = mainAgent;
  }

  public String getMainAgentBin() {
    return mainAgentBin;
  }

  public void setMainAgentBin(String mainAgentBin) {
    this.mainAgentBin = mainAgentBin;
  }

  public String getMainWorkerId() {
    return mainWorkerId;
  }

  public void setMainWorkerId(String mainWorkerId) {
    this.mainWorkerId = mainWorkerId;
  }

  public String getMainCliMode() {
    return mainCliMode;
  }

  public void setMainCliMode(String mainCliMode) {
    this.mainCliMode = mainCliMode == null ? "" : mainCliMode;
  }

  public String getMainPromptKind() {
    return mainPromptKind;
  }

  public void setMainPromptKind(String mainPromptKind) {
    this.mainPromptKind = mainPromptKind == null ? "" : mainPromptKind;
  }

  public String getMainControl() {
    return mainControl;
  }

  public void setMainControl(String mainControl) {
    this.mainControl = mainControl;
  }

  public String getDefaultSubAgent() {
    return defaultSubAgent;
  }

  public void setDefaultSubAgent(String defaultSubAgent) {
    this.defaultSubAgent = defaultSubAgent;
  }

  public int getMaxRunning() {
    return maxRunning;
  }

  public void setMaxRunning(int maxRunning) {
    this.maxRunning = maxRunning;
  }

  public String getNotes() {
    return notes;
  }

  public void setNotes(String notes) {
    this.notes = notes;
  }

  public int getRound() {
    return round;
  }

  public void setRound(int round) {
    this.round = round;
  }

  public List<Stage> getStages() {
    return stages;
  }

  public void setStages(List<Stage> stages) {
    this.stages = stages == null ? Stage.sevenPending() : stages;
  }

  public List<Task> getTasks() {
    return tasks;
  }

  public void setTasks(List<Task> tasks) {
    this.tasks = tasks == null ? new ArrayList<>() : tasks;
  }
}
