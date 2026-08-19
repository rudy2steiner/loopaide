package com.loopaide.session;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionTitleTest {
  @Test
  void placeholderCollapsesWhitespaceAndCapsAt16Chars() {
    assertEquals("实现截断函数并补测试用例，不要改", SessionTitle.placeholder("实现截断函数并补测试用例，不要改别的文件"));
    assertEquals("修登录", SessionTitle.placeholder("  修登录  \n"));
    assertEquals("", SessionTitle.placeholder("   "));
  }

  @Test
  void promptAsksForShortChineseTitleWithoutQuotes() {
    String prompt = SessionTitle.prompt("实现 truncate_number", "先写测试");
    assertTrue(prompt.contains("8-16 字"));
    assertTrue(prompt.contains("实现 truncate_number"));
    assertTrue(prompt.contains("先写测试"));
    assertFalse(prompt.contains("请帮我排查"));
  }

  @Test
  void cleanStripsQuotesAndRejectsGenericNames() {
    assertEquals("实现数字截断", SessionTitle.clean("「实现数字截断」。"));
    assertEquals("", SessionTitle.clean("新对话"));
    assertEquals("", SessionTitle.clean("cursor"));
    assertEquals("", SessionTitle.clean("请帮我修一下"));
  }
}
