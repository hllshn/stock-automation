---
name: stock-automation-conventions
description: Architecture and coding conventions for the stock-automation Spring Boot app (products, sales, customers, debts, transactions, stock reports). Use this when adding or modifying entities, repositories, services, controllers, Thymeleaf pages, or export/report logic in this project.
---

# stock-automation Project Conventions

This is a server-rendered Spring Boot inventory/POS system for a small business
(product/stock, sales, customers, debts, payment installments, transaction ledger,
PDF/Excel reports). Follow the existing layered architecture and conventions below
instead of introducing new patterns.

## Tech Stack

- Java 17, Gradle (`./gradlew`), Spring Boot 3.3.5
- Spring MVC + Thymeleaf (server-rendered HTML, no SPA/JSON API except a couple of
  `@ResponseBody` JSON endpoints)
- Spring Data JPA + PostgreSQL (`runtimeOnly 'org.postgresql:postgresql'`)
- Spring Security with form login (see `config/SecurityConfig.java`)
- Lombok for boilerplate on entities
- Reporting: `com.itextpdf:itextpdf` for PDF, `org.apache.poi` for Excel exports
- Root package: `com.halilsahin.stockautomation`

Build/run/test:
```
./gradlew build
./gradlew bootRun
./gradlew test
```
Docker: `Dockerfile` + `docker-compose.yml` run a Postgres container (`postgres-db`)
alongside the Spring app. Profiles: `application-dev.properties`,
`application-prod.properties` (activate via `spring.profiles.active`).

## Package Layout

```
com.halilsahin.stockautomation/
  entity/        JPA entities (Product, Customer, Sale, SaleItem, Debt, DebtProduct,
                  Installment, Transaction, Document)
  enums/         DebtDirection, DebtType, PaymentMethod, TransactionType, UnitType
  repository/    Spring Data JPA interfaces (one per entity)
  service/       Business logic, constructor-injected repositories
  controller/    Spring MVC controllers returning Thymeleaf view names
  transaction/   Transaction "handler" strategy pattern (see below)
  exception/     Custom runtime exceptions (ProductNotFoundException, InsufficientStockException)
  config/        SecurityConfig etc.
  constants/     Constants.java (shared model-attribute keys, static config strings)
```

When adding a new feature/entity, follow the full vertical slice in this order:
`entity` → `repository` → `service` → `controller` → Thymeleaf templates (+ any
navigation fragment update) → tests.

## Entity Conventions

- Use Lombok `@Getter @Setter @ToString @RequiredArgsConstructor` on entities (see
  `entity/Product.java`). Do not use `@Data` (it generates unsafe equals/hashCode for
  JPA entities).
- Implement `equals`/`hashCode` manually using the Hibernate-proxy-safe pattern already
  present in every entity (checks `HibernateProxy`, compares by `id` only). Copy this
  pattern verbatim for new entities rather than relying on Lombok or IDE-generated
  versions.
- Monetary fields are `BigDecimal` with `@Column(precision = 10, scale = 2)`. Never use
  `double`/`float` for money on entities.
- Enums are persisted with `@Enumerated(EnumType.STRING)`.
- `@Id` uses `@GeneratedValue(strategy = GenerationType.IDENTITY)`.

## Repository Conventions

- Plain `JpaRepository<Entity, Long>` interfaces. Prefer derived query methods
  (`findByBarcode`, `findAllByOrderByIdDesc`, `findByNameContainingIgnoreCase`, ...)
  over `@Query`/native SQL unless the query is too complex for derivation.
- Pagination-capable finder methods should accept/return `Page<T>`/`Pageable` (see
  `ProductRepository`/`ProductService.findAllPaged`).

## Service Conventions

- `@Service @Transactional` classes with constructor injection (`@Autowired` on the
  constructor, final fields) — do not use field injection.
- Throw the project's custom exceptions instead of returning null on "not found"
  (`ProductNotFoundException`, `InsufficientStockException`). Exception messages are in
  Turkish and include identifying details (name/barcode/id).
- Business rules like stock deduction must validate first and throw before mutating
  state (see `ProductService.decreaseStock`).

## Transaction Ledger Pattern

Stock/debt/sale side-effects that need to be recorded as a ledger entry go through the
strategy pattern in `transaction/`:
- `TransactionContext` (builder) carries `relatedEntity`, `amount`, `date`, and an
  `additionalData` map.
- `TransactionHandler` implementations (see `transaction/handler/`) declare
  `supports(TransactionType)` and `handleTransaction(TransactionContext)`.
- `TransactionHandlerFactory` picks the right handler by `TransactionType`
  (`STOCK_IN`, `STOCK_OUT`, etc.).

When adding a new kind of business event that should show up in the transaction
history, add a new `TransactionType` enum value and a corresponding
`TransactionHandler` bean rather than writing ad-hoc `TransactionRepository.save(...)`
calls scattered through controllers (though some older controller code still does this
directly — prefer the handler pattern for new code).

## Controller Conventions

- `@Controller` (not `@RestController`) classes returning Thymeleaf view names;
  `@ResponseBody`/JSON is only used for small AJAX helper endpoints (e.g. barcode
  lookup/check).
- Constructor injection with `@Autowired` constructor, final fields.
- List/search endpoints follow the pagination pattern: `PAGE_SIZE` constant,
  `@RequestParam(defaultValue = "0") int page`, `sortBy`, `direction`, build a `Sort`
  + `PageRequest`, and add `products`/`currentPage`/`totalPages`/`totalItems`/`sortBy`/
  `direction` to the `Model`.
- Mutating endpoints (`POST`) use `RedirectAttributes.addFlashAttribute("success"/
  "error", "...")` with a `redirect:/...` response — do not render a view directly
  after a POST.
- Reuse keys from `constants/Constants.java` for shared model-attribute names instead
  of repeating string literals.

## Language & User-Facing Text

All validation messages, exception messages, and flash messages are written in
**Turkish**. Keep new user-facing strings in Turkish and consistent in tone with
existing ones (e.g. "Ürün bulunamadı", "başarıyla eklendi/güncellendi/silindi").
`messages.properties` holds routing-related keys used by `SecurityConfig`
(`login.path`, `sales.path`, `logout.path`).

## Thymeleaf Templates

- Located in `src/main/resources/templates/`, one file per page, kebab-case names
  matching the controller's returned view name (`edit-product.html`,
  `product-detail.html`, `stock-report.html`, ...).
- Shared/reusable markup goes in `templates/fragments/`.
- When adding a new page, also check whether navigation/fragment templates need a new
  link.

## Reports & Exports

PDF export uses `itextpdf`; Excel export uses Apache POI (`poi`/`poi-ooxml`). Look at
existing usage in `service/DocumentService.java` and `controller/StockReportController.java`
before adding new export logic, and follow the same document-building approach rather
than introducing a different reporting library.

## Security

Auth is configured centrally in `config/SecurityConfig.java` via `SecurityFilterChain`.
Public paths (`/`, static assets, barcode lookup) are explicitly listed with
`permitAll()`; everything else requires authentication. Login page/flow is in
`controller/LoginController.java` + `templates/login.html`. If a new endpoint should be
public, add it to the `permitAll()` matcher list rather than disabling security more
broadly.

## Tests

Tests live under `src/test/java`. Note: `service/SaleServiceTest.java` currently lives
under `src/main/java` (a pre-existing inconsistency) — place new tests under
`src/test/java` following standard Gradle conventions, not next to the class under
`src/main`.
