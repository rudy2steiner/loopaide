## ADDED Requirements

### Requirement: Production beans use one Spring stereotype
Types the daemon can component-scan MUST be registered with `@Component` (or `@RestController` / `@RestControllerAdvice` where that is the Spring contract). `@Configuration` `@Bean` factory methods MUST be limited to Spring callback types (`WebSocketConfigurer`, `WebServerFactoryCustomizer`) and adapter graphs that cannot yet be constructor-injected. Production bean definitions MUST NOT use `@ConditionalOnMissingBean` to leave a hole for tests.

Tests MUST replace collaborators with Spring Test: `@WebMvcTest` plus `@MockBean` for sliced HTTP tests, and `@SpringBootTest` plus `@Primary` or `@MockBean` for full-container tests. Tests MUST NOT require a second production registration style.

#### Scenario: Sliced API test does not need production ConditionalOnMissingBean
- **WHEN** `DaemonApiTest` 使用 `@WebMvcTest` 与 `@MockBean Store` / `LoopService`
- **THEN** 测试 MUST 通过
- **AND** 生产 `Store` / `LoopService` 定义 MUST NOT 依赖 `@ConditionalOnMissingBean`

#### Scenario: Full wiring test overrides Store with Primary
- **WHEN** `WiringTest` 用 `@TestConfiguration` `@Primary Store` 指向临时目录
- **THEN** 容器 MUST 注入该 Store 且 registry / `LoopService` 仍能启动
- **AND** 生产代码 MUST NOT 为这次覆盖准备 `@ConditionalOnMissingBean`
