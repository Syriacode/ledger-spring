package com.syriacode.ledger;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EntryRepository extends JpaRepository<Entry, Long> {

    /** JPQL: SQL over classes and fields (Entry, accountId), not tables and columns. */
    @Query("select coalesce(sum(e.amount), 0) from Entry e where e.accountId = :accountId")
    long balanceOf(@Param("accountId") long accountId);
}
