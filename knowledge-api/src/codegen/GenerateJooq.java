import org.flywaydb.core.Flyway;
import org.jooq.codegen.GenerationTool;
import org.jooq.meta.jaxb.Configuration;
import org.jooq.meta.jaxb.Database;
import org.jooq.meta.jaxb.Generator;
import org.jooq.meta.jaxb.Jdbc;
import org.jooq.meta.jaxb.Target;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Build-time only. Never connects to the application's configured database. */
public class GenerateJooq {
    public static void main(String[] args) throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:16")) {
            postgres.start();
            Flyway.configure()
                    .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("filesystem:" + args[0])
                    .load().migrate();

            GenerationTool.generate(new Configuration()
                    .withJdbc(new Jdbc()
                            .withUrl(postgres.getJdbcUrl())
                            .withUser(postgres.getUsername())
                            .withPassword(postgres.getPassword()))
                    .withGenerator(new Generator()
                            .withDatabase(new Database()
                                    .withName("org.jooq.meta.postgres.PostgresDatabase")
                                    .withInputSchema("public")
                                    .withIncludes("knowledge_item|knowledge_version|note_version|question_version"
                                            + "|question_version_options|tag|knowledge_tag"
                                            + "|audit_log|outbox_event|idempotency_record"))
                            .withTarget(new Target()
                                    .withPackageName("com.secondbrain.api.jooq")
                                    .withDirectory(args[1]))));
        }
    }
}
