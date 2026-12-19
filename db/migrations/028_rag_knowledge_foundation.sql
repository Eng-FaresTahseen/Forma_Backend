-- 028 (RAG Milestone 1): knowledge base foundation (documents, chunks, 768-dimension pgvector embeddings).
-- Forward-only and idempotent: CREATE ... IF NOT EXISTS only, nothing is dropped, truncated or rewritten; re-running is a no-op.
-- Database foundation only: no application code reads or writes these tables yet (RAG stays disabled).
--
-- pgvector: Supabase normally installs extensions into the "extensions" schema (older projects: "public"). This migration
-- looks up where "vector" actually lives (pg_extension) and schema-qualifies the type and operator class from that result.
-- Only if the extension is missing does it create it, in "extensions" when that schema exists, otherwise in "public".
--
-- Security: Supabase exposes "public" tables to the anon / authenticated API roles. These tables are therefore created with
-- row level security ENABLED and NO policies (deny-all for those roles) and with all privileges revoked from them.
-- The backend connects through JDBC as the table owner, which is not subject to RLS (no FORCE), so it is unaffected.

CREATE TABLE IF NOT EXISTS knowledge_documents (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    title        varchar(300) NOT NULL,
    category     varchar(64)  NOT NULL,
    source_type  varchar(32)  NOT NULL,
    source_url   text,
    language     varchar(16)  NOT NULL DEFAULT 'en',
    content_hash varchar(128) NOT NULL,
    status       varchar(16)  NOT NULL DEFAULT 'DRAFT',
    metadata     jsonb        NOT NULL DEFAULT '{}'::jsonb,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    updated_at   timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT ck_knowledge_documents_title        CHECK (btrim(title) <> ''),
    CONSTRAINT ck_knowledge_documents_category     CHECK (btrim(category) <> ''),
    CONSTRAINT ck_knowledge_documents_source_type  CHECK (btrim(source_type) <> ''),
    CONSTRAINT ck_knowledge_documents_source_url   CHECK (source_url IS NULL OR (btrim(source_url) <> '' AND source_url ~* '^https?://')),
    CONSTRAINT ck_knowledge_documents_language     CHECK (language ~ '^[A-Za-z]{2,3}([-_][A-Za-z0-9]{2,8})*$'),
    CONSTRAINT ck_knowledge_documents_content_hash CHECK (btrim(content_hash) <> ''),
    CONSTRAINT ck_knowledge_documents_status       CHECK (status IN ('DRAFT', 'ACTIVE', 'ARCHIVED')),
    CONSTRAINT ck_knowledge_documents_metadata     CHECK (jsonb_typeof(metadata) = 'object')
);
CREATE INDEX IF NOT EXISTS idx_knowledge_documents_category ON knowledge_documents (category);
CREATE INDEX IF NOT EXISTS idx_knowledge_documents_status   ON knowledge_documents (status);

DO $rag$
DECLARE
    v_schema  text;   -- schema that holds the pgvector extension
    v_version text;   -- installed pgvector version
    v_dim     integer;
    v_role    text;
BEGIN
    -- 1. Locate pgvector (never assume "public"); install it only when missing.
    SELECT n.nspname, e.extversion INTO v_schema, v_version
      FROM pg_extension e JOIN pg_namespace n ON n.oid = e.extnamespace
     WHERE e.extname = 'vector';

    IF v_schema IS NULL THEN
        IF EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = 'extensions') THEN
            v_schema := 'extensions';
        ELSE
            v_schema := 'public';
        END IF;
        EXECUTE format('CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA %I', v_schema);
        SELECT n.nspname, e.extversion INTO v_schema, v_version
          FROM pg_extension e JOIN pg_namespace n ON n.oid = e.extnamespace
         WHERE e.extname = 'vector';
    END IF;

    IF v_schema IS NULL THEN
        RAISE EXCEPTION 'pgvector (extension "vector") is not installed and could not be created';
    END IF;

    -- 2. knowledge_chunks. The column type is schema-qualified from the lookup above; the dimension is fixed at 768.
    EXECUTE format($tbl$
        CREATE TABLE IF NOT EXISTS knowledge_chunks (
            id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
            document_id     uuid         NOT NULL,
            chunk_index     integer      NOT NULL,
            content         text         NOT NULL,
            embedding       %I.vector(768),
            embedding_model varchar(100),
            token_count     integer      NOT NULL,
            content_hash    varchar(128) NOT NULL,
            metadata        jsonb        NOT NULL DEFAULT '{}'::jsonb,
            created_at      timestamptz  NOT NULL DEFAULT now(),
            CONSTRAINT fk_knowledge_chunks_document
                FOREIGN KEY (document_id) REFERENCES knowledge_documents (id) ON DELETE CASCADE,
            CONSTRAINT uq_knowledge_chunks_document_index UNIQUE (document_id, chunk_index),
            CONSTRAINT ck_knowledge_chunks_chunk_index   CHECK (chunk_index >= 0),
            CONSTRAINT ck_knowledge_chunks_content       CHECK (btrim(content) <> ''),
            CONSTRAINT ck_knowledge_chunks_token_count   CHECK (token_count >= 0),
            CONSTRAINT ck_knowledge_chunks_content_hash  CHECK (btrim(content_hash) <> ''),
            CONSTRAINT ck_knowledge_chunks_metadata      CHECK (jsonb_typeof(metadata) = 'object'),
            CONSTRAINT ck_knowledge_chunks_embedding_model
                CHECK ((embedding IS NULL AND embedding_model IS NULL)
                    OR (embedding IS NOT NULL AND embedding_model IS NOT NULL AND btrim(embedding_model) <> ''))
        )
    $tbl$, v_schema);

    -- 3. If the table already existed (for example created by hand), refuse to continue unless it is a 768-dimension vector.
    SELECT a.atttypmod INTO v_dim
      FROM pg_attribute a
     WHERE a.attrelid = 'knowledge_chunks'::regclass AND a.attname = 'embedding' AND NOT a.attisdropped;
    IF v_dim IS DISTINCT FROM 768 THEN
        RAISE EXCEPTION 'knowledge_chunks.embedding must be a 768-dimension vector; found typmod %', v_dim;
    END IF;

    -- 4. Vector similarity index: HNSW needs pgvector 0.5.0+. Cosine distance (Gemini embeddings are compared by cosine).
    IF v_version ~ '^[0-9]+\.[0-9]+(\.[0-9]+)?$'
       AND ((string_to_array(v_version || '.0.0', '.'))::int[])[1:3] >= ARRAY[0, 5, 0] THEN
        EXECUTE format(
            'CREATE INDEX IF NOT EXISTS idx_knowledge_chunks_embedding_hnsw ON knowledge_chunks USING hnsw (embedding %I.vector_cosine_ops) WITH (m = 16, ef_construction = 64)',
            v_schema);
    ELSE
        RAISE NOTICE 'pgvector % has no HNSW support (needs 0.5.0+); vector index skipped', v_version;
    END IF;

    -- 5. Lock the tables away from the Supabase API roles (where they exist).
    FOREACH v_role IN ARRAY ARRAY['anon', 'authenticated'] LOOP
        IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = v_role) THEN
            EXECUTE format('REVOKE ALL ON TABLE knowledge_documents, knowledge_chunks FROM %I', v_role);
        END IF;
    END LOOP;
END
$rag$;

-- Row level security: enabled, no policies = deny-all for non-owner, non-BYPASSRLS roles (anon, authenticated).
ALTER TABLE knowledge_documents ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_chunks    ENABLE ROW LEVEL SECURITY;

COMMENT ON TABLE  knowledge_documents IS 'RAG knowledge source documents (metadata only). Backend-only; RLS deny-all for API roles.';
COMMENT ON TABLE  knowledge_chunks    IS 'RAG document chunks with nullable 768-dimension pgvector embeddings. Backend-only; RLS deny-all for API roles.';
COMMENT ON COLUMN knowledge_chunks.embedding IS 'NULL until generated; 768-dimension vector, cosine distance (gemini-embedding-001 at 768 dimensions).';
