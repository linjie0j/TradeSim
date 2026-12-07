package com.tradesim.testing;

import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

import javax.sql.DataSource;
import java.sql.SQLException;

public final class TestDatabaseGuard
        implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final Logger LOG = LoggerFactory.getLogger(TestDatabaseGuard.class);
    private static final String TEST_DATABASE = "trade_sim_test";
    private static final String TEST_JDBC_URL = "jdbc:mysql://127.0.0.1:3306/" + TEST_DATABASE;

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        context.getBeanFactory().addBeanPostProcessor(new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof DataSource dataSource) {
                    verifyTestDatabase(dataSource);
                }
                return bean;
            }
        });
    }

    private void verifyTestDatabase(DataSource dataSource) {
        if (!(dataSource instanceof HikariDataSource hikari)
                || !TEST_JDBC_URL.equals(hikari.getJdbcUrl())) {
            throw new IllegalStateException("数据库测试仅允许使用本机 trade_sim_test 的 Hikari 数据源");
        }

        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT DATABASE()")) {
            if (!result.next() || !TEST_DATABASE.equals(result.getString(1))) {
                throw new IllegalStateException("数据库测试的连接未选中 trade_sim_test");
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("无法确认 trade_sim_test 的数据库连接", exception);
        }

        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement();
             var result = statement.executeQuery("""
                     SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE
                     WHERE (TABLE_SCHEMA = DATABASE() AND REFERENCED_TABLE_SCHEMA <> DATABASE())
                        OR (TABLE_SCHEMA <> DATABASE() AND REFERENCED_TABLE_SCHEMA = DATABASE())
                     """)) {
            if (!result.next() || result.getInt(1) != 0) {
                throw new IllegalStateException("trade_sim_test 存在跨库外键");
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("无法确认 trade_sim_test 的外键隔离", exception);
        }

        LOG.info("隔离数据库已验证 {}", TEST_DATABASE);
    }
}
