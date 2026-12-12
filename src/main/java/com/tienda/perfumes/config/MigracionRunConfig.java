package com.tienda.perfumes.config;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Actualiza bases MySQL antiguas sin modificar los RUN ni el indice unico. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MigracionRunConfig implements ApplicationRunner {

    private final DataSource dataSource;

    public MigracionRunConfig(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) throws SQLException {
        // Los ApplicationRunner se ejecutan despues de inicializar JPA/Hibernate.
        try (Connection conexion = dataSource.getConnection()) {
            // No ejecutar SQL especifico de MySQL en las pruebas con H2.
            if (!"MySQL".equalsIgnoreCase(conexion.getMetaData().getDatabaseProductName())) {
                return;
            }

            boolean admiteNull;
            String tipo;
            try (Statement consulta = conexion.createStatement();
                 ResultSet columnas = consulta.executeQuery(
                         "SELECT IS_NULLABLE, COLUMN_TYPE FROM INFORMATION_SCHEMA.COLUMNS "
                         + "WHERE TABLE_SCHEMA = DATABASE() "
                         + "AND TABLE_NAME = 'usuarios' AND COLUMN_NAME = 'rut'")) {
                if (!columnas.next()) {
                    throw new SQLException("No se encontro usuarios.rut despues de inicializar Hibernate.");
                }
                admiteNull = "YES".equalsIgnoreCase(columnas.getString("IS_NULLABLE"));
                tipo = columnas.getString("COLUMN_TYPE");
            }

            if (admiteNull) {
                System.out.println("Migracion RUN: la columna rut ya admite NULL.");
                return;
            }

            // El modelo original usa VARCHAR(255). Evitar cambios de tipo inesperados.
            if (!"varchar(255)".equalsIgnoreCase(tipo)) {
                throw new SQLException("Tipo inesperado de usuarios.rut: " + tipo
                        + ". Revisar el esquema antes de aplicar la migracion.");
            }

            try (Statement cambio = conexion.createStatement()) {
                cambio.executeUpdate("ALTER TABLE usuarios MODIFY COLUMN rut VARCHAR(255) NULL");
            }
            System.out.println("Migracion RUN: columna rut actualizada para permitir cuentas Google sin RUN.");
        }
    }
}
