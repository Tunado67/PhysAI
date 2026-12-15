# 18 — Phase 2 Document Ingestion contract (design only)

## Boundary

Core Knowledge Graph and imported document knowledge are separate stores/domains. A document may link to existing KG IDs for scope, but ingestion must never add/update core nodes, IDs, relationships, BKT or misconceptions silently. Importing a document is local user data and does not require APK rebuild or model retraining.

```text
SAF picker -> URI grant -> ingestion coordinator
 -> format extractor (PDF / DOCX / JSON / JSONL / HTML)
 -> page/section-preserving normalized blocks
 -> on-device OCR for scanned/image pages when needed
 -> semantic chunker with stable provenance IDs
 -> Room transaction (document metadata + chunks)
 -> existing FTS4 triggers/index
 -> Phase 1 document retriever adapter -> common evidence boundary
```

## Interfaces/data requirements

Use existing `ImportedDocumentEntity`, `KnowledgeChunkEntity`, `ImportedKnowledgeDao`, and FTS4 as candidates; audit found no producer/call path. Before implementation resolve the existing globally unique chunk content hash and document replacement semantics. Persist SAF permission or copy to app-private storage; hash content for duplicate detection. Use explicit states, atomic document/chunk writes, retry, deletion cascade plus FTS maintenance, and tested index rebuild/reopen behavior.

Extractors return original locator information (PDF page, DOCX heading/paragraph, JSON path/record, JSONL line/record ID, HTML heading/anchor). OCR output must identify page and extraction method. Keep extraction confidence separate from retrieval score. FTS is local/offline lexical candidate index; current corpus BM25 remains independently available as fallback. No vector DB unless measured evaluation demonstrates need.

## Format/operational contract

- PDF: local text extraction with page boundaries; OCR only for image-only pages; scanned/extraction failure explicit.
- DOCX: preserve heading/paragraph order; avoid flattening provenance.
- JSON/JSONL: validate records and preserve JSON path/line and source fields.
- HTML: remove script/style and preserve headings/anchors; process locally.
- SAF: use content URI streams and persist read permission; do not assume filesystem path.
- Chunking: semantic boundaries with bounded size/overlap, deterministic IDs and versioned policy.
- Storage: Room transaction; document delete removes chunks and FTS rows; duplicate import is explicit; restart and rebuild are verified.
- OCR: on-device only, no remote upload; existing ML Kit dependency is currently used for problem-image extraction, not a document ingestion pipeline.

No parser/worker dependency is selected in this contract. Compatibility (min SDK 28), license, maintenance and offline operation must be verified before Phase 2 dependency changes. Phase 1 only defines the common retriever/evidence contract.
