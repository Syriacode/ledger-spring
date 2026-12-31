package com.syriacode.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

/** Spring writes the class behind this interface: save, findById, existsById and more. */
public interface AccountRepository extends JpaRepository<Account, Long> {
}
