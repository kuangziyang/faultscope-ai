package com.example.exceptionagent.config;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;

@Service
public class KnowledgeDocumentService {
    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public KnowledgeDocumentService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public KnowledgeDocumentService(@Nullable JdbcTemplate jdbcTemplate, boolean ignored) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<KnowledgeDocument> list() {
        if (jdbcTemplate == null) {
            return List.of();
        }
        return jdbcTemplate.query("""
                        select id, title, tags, summary, symptoms, mechanisms, hypotheses,
                               evidence_gaps, investigation_steps, acceptance_criteria,
                               anti_patterns, content, enabled
                        from knowledge_document
                        order by updated_at desc, id desc
                        """,
                (rs, rowNum) -> new KnowledgeDocument(
                        rs.getLong("id"),
                        rs.getString("title"),
                        rs.getString("tags"),
                        rs.getString("summary"),
                        rs.getString("symptoms"),
                        rs.getString("mechanisms"),
                        rs.getString("hypotheses"),
                        rs.getString("evidence_gaps"),
                        rs.getString("investigation_steps"),
                        rs.getString("acceptance_criteria"),
                        rs.getString("anti_patterns"),
                        rs.getString("content"),
                        rs.getBoolean("enabled")
                ));
    }

    public List<KnowledgeDocument> search(List<String> keywords, int maxFiles, int maxBytes) {
        if (jdbcTemplate == null) {
            return List.of();
        }
        return list().stream()
                .filter(KnowledgeDocument::enabled)
                .filter(document -> matches(document, keywords))
                .limit(maxFiles)
                .map(document -> document.trimForSearchResult(maxBytes / Math.max(1, maxFiles)))
                .toList();
    }

    @Transactional
    public List<KnowledgeDocument> saveAll(List<KnowledgeDocument> documents) {
        if (jdbcTemplate == null) {
            return List.of();
        }
        for (KnowledgeDocument document : documents) {
            save(document);
        }
        return list();
    }

    public void save(KnowledgeDocument document) {
        if (document.id() == null) {
            jdbcTemplate.update("""
                            insert into knowledge_document(title, tags, summary, symptoms, mechanisms,
                                                           hypotheses, evidence_gaps, investigation_steps,
                                                           acceptance_criteria, anti_patterns, content, enabled)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                    document.title(), document.tags(), document.summary(), document.symptoms(), document.mechanisms(),
                    document.hypotheses(), document.evidenceGaps(), document.investigationSteps(),
                    document.acceptanceCriteria(), document.antiPatterns(), document.content(), document.enabled());
            return;
        }
        jdbcTemplate.update("""
                        update knowledge_document
                        set title = ?, tags = ?, summary = ?, symptoms = ?, mechanisms = ?,
                            hypotheses = ?, evidence_gaps = ?, investigation_steps = ?,
                            acceptance_criteria = ?, anti_patterns = ?, content = ?, enabled = ?
                        where id = ?
                        """,
                document.title(), document.tags(), document.summary(), document.symptoms(), document.mechanisms(),
                document.hypotheses(), document.evidenceGaps(), document.investigationSteps(),
                document.acceptanceCriteria(), document.antiPatterns(), document.content(), document.enabled(), document.id());
    }

    public void delete(long id) {
        if (jdbcTemplate != null) {
            jdbcTemplate.update("delete from knowledge_document where id = ?", id);
        }
    }

    private boolean matches(KnowledgeDocument document, List<String> keywords) {
        if (keywords.isEmpty()) {
            return true;
        }
        String text = document.wikiText().toLowerCase(Locale.ROOT);
        return keywords.stream().anyMatch(text::contains);
    }
}
