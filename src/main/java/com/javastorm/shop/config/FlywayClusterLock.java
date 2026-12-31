package com.javastorm.shop.config;

import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 多个节点同时启动时，让它们一个一个地升级表结构。
 *
 * <p>Flyway 自带的锁只管建历史表和执行脚本，不管之前的“历史表在不在、库是不是空的”判断。空库上两个节点同时启动时，
 * 一个刚建好历史表，另一个会把它当成“没有历史表的旧库”去做 baseline，然后报错退出。这里用 MySQL 的命名锁把整个过程包起来：
 * 后到的节点等前一个完成后再开始判断。节点中途崩溃时连接断开，MySQL 会自动释放锁。
 *
 * <p>H2 只用于单机运行，不需要加锁。
 */
@Component
public class FlywayClusterLock implements FlywayMigrationStrategy {

    private static final Logger log = LoggerFactory.getLogger(FlywayClusterLock.class);
    /** 命名锁在整个 MySQL 服务器上共用，名字里带上库名，同一台服务器上的其他商城库（如预发布）互不影响；MD5 避免超过 64 个字符。 */
    private static final String LOCK_NAME = "CONCAT('storm-shop-flyway-', MD5(DATABASE()))";
    private static final int WAIT_SECONDS = 600;

    @Override
    public void migrate(Flyway flyway) {
        try (Connection connection = flyway.getConfiguration().getDataSource().getConnection()) {
            if ("MySQL".equals(connection.getMetaData().getDatabaseProductName())) {
                migrateWithLock(flyway, connection);
                return;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("升级表结构前无法取得数据库锁", e);
        }
        flyway.migrate();
    }

    private void migrateWithLock(Flyway flyway, Connection connection) throws SQLException {
        try (PreparedStatement lock = connection.prepareStatement("SELECT GET_LOCK(" + LOCK_NAME + ", ?)")) {
            lock.setInt(1, WAIT_SECONDS);
            try (ResultSet result = lock.executeQuery()) {
                if (!result.next() || result.getInt(1) != 1) {
                    throw new IllegalStateException("等了 " + WAIT_SECONDS + " 秒，另一个节点仍在升级表结构");
                }
            }
        }
        try {
            flyway.migrate();
        } finally {
            release(connection);
        }
    }

    /** 释放失败不影响启动结果，也不能盖住迁移本身的错误：连接断开时 MySQL 会自动释放。 */
    private void release(Connection connection) {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SELECT RELEASE_LOCK(" + LOCK_NAME + ")");
        } catch (SQLException e) {
            log.warn("释放表结构升级锁失败，连接断开后会自动释放", e);
        }
    }
}
