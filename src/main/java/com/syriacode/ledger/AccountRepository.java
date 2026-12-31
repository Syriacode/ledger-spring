package com.syriacode.ledger;

import java.util.Collection;
import java.util.List;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Spring writes the class behind this interface: save, findById, existsById and more. */
public interface AccountRepository extends JpaRepository<Account, Long> {

    /**
     * Reads these accounts and locks their rows until the transaction ends.
     * Always lowest id first, so two transfers can't wait for each other forever.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id in :ids order by a.id")
    List<Account> lockAll(@Param("ids") Collection<Long> ids);
}
