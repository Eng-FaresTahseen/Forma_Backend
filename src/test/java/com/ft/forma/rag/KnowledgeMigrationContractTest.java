package com.ft.forma.rag;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Static contract of db/migrations/028_rag_knowledge_foundation.sql. It cannot prove the SQL runs on PostgreSQL
 * (no database is used here); it guards the properties the milestone promises.
 */
class KnowledgeMigrationContractTest {

    private static final Path FILE = Path.of("db/migrations/028_rag_knowledge_foundation.sql");

    private static String sql() throws IOException {
        return Files.readString(FILE).replace("\r\n", "\n");
    }

    /** The SQL with -- comments removed, so prose cannot satisfy or break an assertion. */
    private static String code() throws IOException {
        return sql().replaceAll("(?m)--.*$", "");
    }

    @Test
    void isTheNextAndOnlyMigrationNumber028() throws IOException {
        List<String> numbers = new ArrayList<>();
        try (Stream<Path> s = Files.list(Path.of("db/migrations"))) {
            s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".sql")).forEach(n -> numbers.add(n.substring(0, 3)));
        }
        assertEquals(1, numbers.stream().filter("028"::equals).count());
        assertTrue(numbers.stream().allMatch(n -> n.compareTo("028") <= 0), "028 must be the latest migration");
        assertTrue(numbers.contains("027"));
    }

    @Test
    void isForwardOnlyAndIdempotent() throws IOException {
        String c = code();
        assertFalse(Pattern.compile("(?i)\\b(DROP|TRUNCATE|DELETE\\s+FROM|UPDATE\\s+\\w+\\s+SET)\\b").matcher(c).find(),
                "migration must not drop, truncate or rewrite anything");
        assertFalse(Pattern.compile("(?i)ALTER\\s+TABLE\\s+(?!knowledge_)").matcher(c).find(), "must not alter existing tables");
        for (Matcher m = Pattern.compile("(?i)CREATE\\s+(UNIQUE\\s+)?(TABLE|INDEX|EXTENSION)\\s+(?!IF NOT EXISTS)").matcher(c); m.find(); ) {
            fail("CREATE without IF NOT EXISTS: " + c.substring(m.start(), Math.min(c.length(), m.end() + 40)));
        }
    }

    @Test
    void vectorColumnIsExactly768AndSchemaQualified() throws IOException {
        String c = code();
        Matcher m = Pattern.compile("(\\S*)vector\\((\\d+)\\)").matcher(c);
        int found = 0;
        while (m.find()) {
            found++;
            assertEquals("768", m.group(2), "every vector(...) must be 768");
            assertEquals("%I.", m.group(1), "vector type must be schema-qualified via the looked-up schema");
        }
        assertEquals(1, found, "exactly one vector(...) type: knowledge_chunks.embedding");
        assertTrue(c.contains("embedding       %I.vector(768),"), "embedding column is nullable vector(768)");
        assertTrue(c.contains("pg_extension"), "pgvector schema must be looked up, not assumed");
        assertTrue(c.contains("%I.vector_cosine_ops"), "operator class must be schema-qualified");
        assertTrue(c.contains("USING hnsw"));
        assertTrue(c.contains("atttypmod") && c.contains("IS DISTINCT FROM 768"), "existing table is verified to be 768-dim");
    }

    @Test
    void foreignKeyAndUniquenessAreDefined() throws IOException {
        String c = code();
        assertTrue(c.contains("FOREIGN KEY (document_id) REFERENCES knowledge_documents (id) ON DELETE CASCADE"));
        assertTrue(c.contains("UNIQUE (document_id, chunk_index)"));
        assertEquals(2, count(c, "id +uuid PRIMARY KEY DEFAULT gen_random_uuid\\(\\)"));
        assertTrue(c.contains("status IN ('DRAFT', 'ACTIVE', 'ARCHIVED')"));
        assertTrue(c.contains("DEFAULT 'DRAFT'"));
        assertEquals(2, count(c, "jsonb_typeof\\((metadata)\\) = 'object'"));
        assertTrue(c.contains("idx_knowledge_documents_category") && c.contains("idx_knowledge_documents_status"));
    }

    @Test
    void embeddingAndModelAreSetTogether() throws IOException {
        String c = code();
        assertTrue(c.contains("embedding_model varchar(100),"), "embedding_model is nullable");
        assertTrue(c.contains("(embedding IS NULL AND embedding_model IS NULL)"));
        assertTrue(c.contains("embedding IS NOT NULL AND embedding_model IS NOT NULL"));
    }

    @Test
    void tablesAreNotPubliclyAccessible() throws IOException {
        String c = code();
        assertTrue(c.contains("ALTER TABLE knowledge_documents ENABLE ROW LEVEL SECURITY"));
        assertTrue(c.contains("ALTER TABLE knowledge_chunks    ENABLE ROW LEVEL SECURITY"));
        assertTrue(c.contains("'anon', 'authenticated'"));
        assertTrue(c.contains("REVOKE ALL ON TABLE knowledge_documents, knowledge_chunks FROM %I"));
        assertFalse(Pattern.compile("(?i)\\bGRANT\\b|CREATE\\s+POLICY|FORCE\\s+ROW|DISABLE\\s+ROW").matcher(c).find(),
                "no grants or policies: deny-all for API roles");
    }

    @Test
    void noApplicationEntityMapsTheKnowledgeTables() throws IOException {
        // ddl-auto=update and the H2 context test must never see a pgvector column.
        try (Stream<Path> s = Files.walk(Path.of("src/main/java"))) {
            for (Path p : (Iterable<Path>) s.filter(f -> f.toString().endsWith(".java"))::iterator) {
                assertFalse(Pattern.compile("@Table\\([^)]*knowledge_").matcher(Files.readString(p)).find(),
                        p + " must not map the knowledge tables yet");
            }
        }
    }

    private static int count(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        int n = 0;
        while (m.find()) n++;
        return n;
    }
}
