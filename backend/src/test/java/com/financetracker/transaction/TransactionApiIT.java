package com.financetracker.transaction;

import static com.financetracker.common.domain.TransactionType.EXPENSE;
import static com.financetracker.common.domain.TransactionType.INCOME;
import static com.financetracker.support.TestData.aCategory;
import static com.financetracker.support.TestData.anAppUser;
import static com.financetracker.support.TestData.anExpense;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.financetracker.category.Category;
import com.financetracker.category.CategoryRepository;
import com.financetracker.common.config.AppProperties;
import com.financetracker.common.domain.TransactionType;
import com.financetracker.support.DatabaseCleaner;
import com.financetracker.support.TestcontainersConfiguration;
import com.financetracker.user.AppUserRepository;

import jakarta.persistence.EntityManagerFactory;

/**
 * The Transactions API end to end: real HTTP to a running server, through security, controller and service, into
 * PostgreSQL with the real Flyway schema, constraints and V5 seed data
 *
 * Only what needs the whole stack is tested here. The rules behind each 404/422 are in TransactionServiceTest,
 * the ordering and ownership queries in TransactionRepositoryIT, and the 400s in TransactionControllerTest
 *
 * Every request acts as the default user. Data the API can't create (another user's rows, many transactions at
 * once) is inserted through the repositories. {@link DatabaseCleaner} removes it all after each test
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import({TestcontainersConfiguration.class, DatabaseCleaner.class})
class TransactionApiIT {

    private static final String BASE = "/api/transactions";

    /** ISO-8601 in UTC: the trailing Z is what proves the zone */
    private static final String ISO_UTC = "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,9})?Z";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AppProperties appProperties;

    @Autowired
    private AppUserRepository users;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private TransactionRepository transactions;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @AfterEach
    void restoreSeedState() {
        databaseCleaner.restoreSeedState();
    }

    @Test
    void roundTrip_createGetUpdateGetDelete() {
        long food = seededCategoryId("Food & Groceries", EXPENSE);
        long salary = seededCategoryId("Salary", INCOME);

        // Create: 201, Location points at it, and 54.3 comes back as 54.30
        EntityExchangeResult<TransactionResponse> createResult = client.post().uri(BASE)
                .contentType(MediaType.APPLICATION_JSON)
                .body(json("Groceries", "54.3", EXPENSE, food))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(TransactionResponse.class).returnResult();
        TransactionResponse created = createResult.getResponseBody();
        URI location = createResult.getResponseHeaders().getLocation();
        assertThat(location.getPath()).isEqualTo(BASE + "/" + created.id());
        // BigDecimal.equals compares the scale too: 54.3 would not be equal to 54.30
        assertThat(created.amount()).isEqualTo(new BigDecimal("54.30"));
        assertThat(created.category().id()).isEqualTo(food);
        // Checked on the raw JSON: parsing it into an Instant would accept any offset
        String rawJson = new String(createResult.getResponseBodyContent(), StandardCharsets.UTF_8);
        assertThat(rawJson)
                .containsPattern("\"createdAt\":\"" + ISO_UTC + "\"")
                .containsPattern("\"updatedAt\":\"" + ISO_UTC + "\"");

        // Get: exactly what create returned, so the response was built from the stored values
        assertThat(get(location)).isEqualTo(created);

        // Update: a new category, type and amount
        TransactionResponse updated = client.put().uri(location)
                .contentType(MediaType.APPLICATION_JSON)
                .body(json("Bonus", "1200", INCOME, salary))
                .exchange()
                .expectStatus().isOk()
                .expectBody(TransactionResponse.class).returnResult().getResponseBody();
        assertThat(updated.type()).isEqualTo(INCOME);
        assertThat(updated.category().id()).isEqualTo(salary);
        assertThat(updated.amount()).isEqualTo(new BigDecimal("1200.00"));

        // Get: equal to the PUT response in every field, so it returned the stored updatedAt and amount
        TransactionResponse reloaded = get(location);
        assertThat(reloaded).isEqualTo(updated);
        assertThat(reloaded.createdAt()).isEqualTo(created.createdAt());

        // Delete: 204, then it's gone
        client.delete().uri(location).exchange().expectStatus().isNoContent();
        client.get().uri(location).exchange().expectStatus().isNotFound();
    }

    @Test
    void amounts_areStoredAndReturnedExactly() {
        // 0.10 and 0.20 have no exact binary (double) form: a lossy step anywhere would change them
        TransactionResponse income = create(json("Refund", "0.10", INCOME, seededCategoryId("Gifts", INCOME)));
        TransactionResponse expense = create(json("Gum", "0.20", EXPENSE, seededCategoryId("Shopping", EXPENSE)));

        assertThat(income.amount()).isEqualTo(new BigDecimal("0.10"));
        assertThat(expense.amount()).isEqualTo(new BigDecimal("0.20"));
        assertThat(jdbc.queryForList("SELECT amount FROM transactions ORDER BY amount", BigDecimal.class))
                .containsExactly(new BigDecimal("0.10"), new BigDecimal("0.20"));
    }

    @Nested
    class UnusableCategory_is422_andSavesNothing {

        @Test
        void thatDoesNotExist() {
            assertRejected(json("Groceries", "10", EXPENSE, Long.MAX_VALUE));
        }

        @Test
        void ofAnotherUser() {
            assertRejected(json("Groceries", "10", EXPENSE, anotherUsersCategory().getId()));
        }

        @Test
        void ofTheOtherType() {
            assertRejected(json("Groceries", "10", EXPENSE, seededCategoryId("Salary", INCOME)));
        }

        private void assertRejected(String body) {
            client.post().uri(BASE)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange()
                    .expectStatus().isEqualTo(422)
                    .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON);

            assertThat(transactions.count()).isZero();
        }
    }

    @Test
    void anotherUsersTransaction_is404OnGetPutAndDelete_andStaysUnchanged() {
        Transaction theirs = transactions.save(
                anExpense().in(anotherUsersCategory()).describedAs("Theirs").amount("10.00").build());
        String uri = BASE + "/" + theirs.getId();

        client.get().uri(uri).exchange().expectStatus().isNotFound();
        client.put().uri(uri)
                .contentType(MediaType.APPLICATION_JSON)
                .body(json("Hijacked", "99", EXPENSE, seededCategoryId("Food & Groceries", EXPENSE)))
                .exchange()
                .expectStatus().isNotFound();
        client.delete().uri(uri).exchange().expectStatus().isNotFound();

        Transaction reloaded = transactions.findById(theirs.getId()).orElseThrow();
        assertThat(reloaded.getDescription()).isEqualTo("Theirs");
        assertThat(reloaded.getAmount()).isEqualTo(new BigDecimal("10.00"));
    }

    @Test
    void list_isAPageOfTheUsersTransactions_newestFirst() {
        Category food = categories.findById(seededCategoryId("Food & Groceries", EXPENSE)).orElseThrow();
        transactions.save(anExpense().in(food).on("2026-01-10").build());
        Transaction march = transactions.save(anExpense().in(food).on("2026-03-10").build());
        Transaction february = transactions.save(anExpense().in(food).on("2026-02-10").build());
        // The newest of all: it would come first if the list leaked other users' rows
        transactions.save(anExpense().in(anotherUsersCategory()).on("2026-04-10").build());

        client.get().uri(BASE + "?page=0&size=2")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content[*].id").isEqualTo(List.of(
                        march.getId().intValue(), february.getId().intValue()))
                .jsonPath("$.page").isEqualTo(0)
                .jsonPath("$.size").isEqualTo(2)
                .jsonPath("$.totalElements").isEqualTo(3)
                .jsonPath("$.totalPages").isEqualTo(2);
    }

    @Test
    void listingAPageOf20_runs2Queries_notOnePerCategory() {
        // A category each, so an N+1 problem would show as 20 extra queries rather than being absorbed by the
        // persistence context after the first load of a shared category
        for (int i = 0; i < 20; i++) {
            Category category = categories.save(aCategory().ownedBy(appProperties.defaultUserId()).build());
            transactions.save(anExpense().in(category).build());
        }
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        try {
            statistics.clear();

            client.get().uri(BASE + "?size=20")
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody().jsonPath("$.content.length()").isEqualTo(20);

            // The page (with its categories joined) and the count
            assertThat(statistics.getPrepareStatementCount()).isEqualTo(2);
        } finally {
            // The application context is shared with other test classes
            statistics.setStatisticsEnabled(false);
        }
    }

    // --- helpers ---

    private static String json(String description, String amount, TransactionType type, long categoryId) {
        return """
                {"description": "%s", "amount": %s, "type": "%s", "categoryId": %d, "transactionDate": "2026-11-03"}
                """.formatted(description, amount, type, categoryId);
    }

    private TransactionResponse create(String body) {
        return client.post().uri(BASE)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange()
                .expectStatus().isCreated()
                .expectBody(TransactionResponse.class).returnResult().getResponseBody();
    }

    private TransactionResponse get(URI location) {
        return client.get().uri(location)
                .exchange()
                .expectStatus().isOk()
                .expectBody(TransactionResponse.class).returnResult().getResponseBody();
    }

    /** A category from V5__seed_default_user_and_categories.sql */
    private long seededCategoryId(String name, TransactionType type) {
        return jdbc.queryForObject("SELECT id FROM categories WHERE user_id = ? AND name = ? AND type = ?",
                Long.class, appProperties.defaultUserId(), name, type.name());
    }

    private Category anotherUsersCategory() {
        long otherUserId = users.save(anAppUser().build()).getId();
        return categories.save(aCategory().ownedBy(otherUserId).withType(EXPENSE).build());
    }
}
