-- PostgreSQL + pgvector only. Adds a second vector column for a learned embedding model (768 numbers per chunk).
-- The old vector(64) column stays: it holds the local hashing vectors used by tests and offline runs.
-- embedding_768_model records which model wrote the vector, because vectors from two models must never be compared.
ALTER TABLE knowledge_chunks ADD COLUMN embedding_768 vector(768);
ALTER TABLE knowledge_chunks ADD COLUMN embedding_768_model VARCHAR(60);
CREATE INDEX ix_chunks_embedding_768 ON knowledge_chunks USING hnsw (embedding_768 vector_cosine_ops);
