/*
 * Copyright 2026 Red Hat, Inc. and/or its affiliates
 * and other contributors as indicated by the @author tags.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.keycloak.tests.db;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import org.keycloak.connections.jpa.dialect.KeycloakOracleDialect;
import org.keycloak.testframework.annotations.InjectTestDatabase;
import org.keycloak.testframework.annotations.KeycloakIntegrationTest;
import org.keycloak.testframework.conditions.DisabledForDatabases;
import org.keycloak.testframework.database.DatabaseConfig;
import org.keycloak.testframework.database.DatabaseConfigBuilder;
import org.keycloak.testframework.database.TestDatabase;
import org.keycloak.testframework.injection.LifeCycle;
import org.keycloak.tests.suites.DatabaseTest;

import org.hibernate.SessionFactory;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Checks that Oracle ignores a duplicate only on the named conflict columns.
 */
@KeycloakIntegrationTest
@DatabaseTest
@DisabledForDatabases({ "dev-mem", "dev-file", "postgres", "mariadb", "mysql", "mssql", "tidb", "edb", "remote" })
public class OracleConflictTest {

    @InjectTestDatabase(config = OracleConflictDatabaseConfig.class, lifecycle = LifeCycle.CLASS)
    TestDatabase database;

    private StandardServiceRegistry registry;
    private SessionFactory sessionFactory;

    @BeforeEach
    public void createSessionFactory() {
        var config = database.serverConfig();
        registry = new StandardServiceRegistryBuilder()
                .applySetting("hibernate.connection.driver_class", "oracle.jdbc.OracleDriver")
                .applySetting("hibernate.connection.url", config.get("db-url"))
                .applySetting("hibernate.connection.username", config.get("db-username"))
                .applySetting("hibernate.connection.password", config.get("db-password"))
                .applySetting("hibernate.dialect", KeycloakOracleDialect.class.getName())
                .applySetting("hibernate.hbm2ddl.auto", "create-drop")
                .build();
        sessionFactory = new MetadataSources(registry).addAnnotatedClass(CompositeEntity.class)
                .buildMetadata().buildSessionFactory();
    }

    @AfterEach
    public void closeSessionFactory() {
        if (sessionFactory != null) {
            sessionFactory.close();
        }
        if (registry != null) {
            StandardServiceRegistryBuilder.destroy(registry);
        }
    }

    @Test
    public void compositeConflictSuppressesOnlyItsOwnUniqueConstraint() {
        String hql = "insert into OracleCompositeConflict (id, realmId, externalId) values (:id, :realm, :external)"
                + " on conflict (realmId, externalId) do nothing";
        try (var session = sessionFactory.openSession()) {
            session.beginTransaction();
            assertEquals(1, session.createMutationQuery(hql).setParameter("id", 1)
                    .setParameter("realm", 7).setParameter("external", "key").executeUpdate());
            assertEquals(0, session.createMutationQuery(hql).setParameter("id", 2)
                    .setParameter("realm", 7).setParameter("external", "key").executeUpdate());
            session.getTransaction().commit();
        }
        try (var session = sessionFactory.openSession()) {
            session.beginTransaction();
            try {
                assertThrows(ConstraintViolationException.class, () -> session.createMutationQuery(hql).setParameter("id", 1)
                        .setParameter("realm", 8).setParameter("external", "different-key").executeUpdate());
            } finally {
                session.getTransaction().rollback();
            }
        }
    }

    public static class OracleConflictDatabaseConfig implements DatabaseConfig {
        @Override
        public DatabaseConfigBuilder configure(DatabaseConfigBuilder database) {
            return database.preventReuse(true);
        }
    }

    @Entity(name = "OracleCompositeConflict")
    @Table(uniqueConstraints = @UniqueConstraint(columnNames = { "realm_id", "external_id" }))
    public static class CompositeEntity {
        @Id
        private int id;
        @Column(name = "realm_id")
        private int realmId;
        @Column(name = "external_id")
        private String externalId;
    }
}
