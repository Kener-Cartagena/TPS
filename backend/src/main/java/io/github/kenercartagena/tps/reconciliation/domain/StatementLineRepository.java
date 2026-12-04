package io.github.kenercartagena.tps.reconciliation.domain;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StatementLineRepository extends JpaRepository<StatementLine, UUID> {

    /** The statement a run read, in its order. */
    Page<StatementLine> findByRunIdOrderByLineNumber(UUID runId, Pageable pageable);
}
