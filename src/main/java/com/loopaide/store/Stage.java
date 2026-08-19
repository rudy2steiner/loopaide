package com.loopaide.store;

import java.util.ArrayList;
import java.util.List;

public class Stage {
  public static final List<String> IDS = List.of("f1", "f2", "f3", "f4", "f5", "f6", "f7");

  private String id;
  private String status = "pending";
  private boolean stale;

  public static List<Stage> sevenPending() {
    List<Stage> out = new ArrayList<>(IDS.size());
    for (String id : IDS) {
      Stage stage = new Stage();
      stage.setId(id);
      stage.setStatus("pending");
      stage.setStale(false);
      out.add(stage);
    }
    return out;
  }

  public static boolean isSeven(List<Stage> stages) {
    if (stages == null || stages.size() != IDS.size()) {
      return false;
    }
    for (int i = 0; i < IDS.size(); i++) {
      Stage stage = stages.get(i);
      if (stage == null || !IDS.get(i).equals(stage.getId())) {
        return false;
      }
    }
    return true;
  }

  public String getId() {
    return id;
  }

  public void setId(String id) {
    this.id = id;
  }

  public String getStatus() {
    return status;
  }

  public void setStatus(String status) {
    this.status = status;
  }

  public boolean isStale() {
    return stale;
  }

  public void setStale(boolean stale) {
    this.stale = stale;
  }
}
