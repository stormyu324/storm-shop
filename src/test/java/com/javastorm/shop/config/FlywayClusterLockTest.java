package com.javastorm.shop.config;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** 两个节点同时启动时的表结构升级。用的是 MySQL 的锁，只在 MySQL 上跑测试时执行（CI 的 test-mysql 任务）。 */
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = "jdbc:mysql:.*")
class FlywayClusterLockTest {

    private final String database = "shop_test_" + UUID.randomUUID().toString().substring(0, 8);
    private final JdbcTemplate server = new JdbcTemplate(dataSource(System.getProperty("spring.datasource.url")));
    private DriverManagerDataSource dataSource;

    @BeforeEach
    void createDatabase() {
        server.execute("CREATE DATABASE " + database + " CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");
        dataSource = dataSource(System.getProperty("spring.datasource.url")
                .replaceFirst("^(jdbc:mysql://[^/]+/)[^?]*", "$1" + database));
    }

    @AfterEach
    void dropDatabase() {
        server.execute("DROP DATABASE " + database);
    }

    /** 空库：第一个节点刚建好历史表、还没执行脚本时第二个节点启动，这正是以前会报 “Unable to baseline” 的时刻。 */
    @Test
    void secondNodeWaitsWhileFirstNodeCreatesTables() throws Exception {
        startTwoNodesAndCheckTheyTakeTurns();

        assertThat(history()).startsWith("1:SQL").doesNotContain("1:BASELINE");
    }

    /** 引入 Flyway 之前的旧库（有表、没有历史表）：仍然先 baseline 到版本 1，再执行后面的脚本。 */
    @Test
    void oldDatabaseIsStillBaselined() throws Exception {
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/mysql/V1__init_schema.sql")).execute(dataSource);

        startTwoNodesAndCheckTheyTakeTurns();

        assertThat(history()).startsWith("1:BASELINE", "2:SQL").doesNotContain("1:SQL");
    }

    private void startTwoNodesAndCheckTheyTakeTurns() throws Exception {
        CountDownLatch firstIsMigrating = new CountDownLatch(1);
        CountDownLatch firstMayContinue = new CountDownLatch(1);
        CountDownLatch secondStartedFlyway = new CountDownLatch(1);

        CompletableFuture<Void> first = startNode(Event.BEFORE_MIGRATE, () -> {
            firstIsMigrating.countDown();
            await(firstMayContinue);
        });
        CompletableFuture<Void> second = null;
        try {
            await(firstIsMigrating);
            second = startNode(Event.BEFORE_VALIDATE, secondStartedFlyway::countDown);
            assertThat(secondStartedFlyway.await(2, TimeUnit.SECONDS))
                    .as("第一个节点还没完成时，第二个节点不应开始检查表结构").isFalse();
        } finally {
            firstMayContinue.countDown();
            first.get(60, TimeUnit.SECONDS);
            if (second != null) {
                second.get(60, TimeUnit.SECONDS);
            }
        }
        assertThat(secondStartedFlyway.getCount()).isZero();
        assertThat(new JdbcTemplate(dataSource).queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 0", Integer.class)).isZero();
        assertThat(history()).doesNotHaveDuplicates().hasSizeGreaterThan(2);
    }

    /** 和 application.properties 里的 Flyway 设置一致。 */
    private CompletableFuture<Void> startNode(Event event, Runnable action) {
        Flyway flyway = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration/common", "classpath:db/migration/mysql")
                .baselineOnMigrate(true)
                .baselineVersion("1")
                .callbacks(new OnEvent(event, action))
                .load();
        return CompletableFuture.runAsync(() -> new FlywayClusterLock().migrate(flyway));
    }

    private List<String> history() {
        return new JdbcTemplate(dataSource).queryForList(
                "SELECT CONCAT(version, ':', type) FROM flyway_schema_history ORDER BY installed_rank", String.class);
    }

    private static DriverManagerDataSource dataSource(String url) {
        return new DriverManagerDataSource(url, System.getProperty("spring.datasource.username"),
                System.getProperty("spring.datasource.password"));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(60, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private record OnEvent(Event event, Runnable action) implements Callback {
        @Override
        public boolean supports(Event candidate, Context context) {
            return candidate == event;
        }

        @Override
        public boolean canHandleInTransaction(Event candidate, Context context) {
            return true;
        }

        @Override
        public void handle(Event candidate, Context context) {
            action.run();
        }

        @Override
        public String getCallbackName() {
            return "test-" + event.getId();
        }
    }
}
