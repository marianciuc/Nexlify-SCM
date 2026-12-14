package com.marianciuc.nexifly.billing.settlement;


import org.springframework.data.jpa.repository.JpaRepository;

public interface CounterpartySnapshotRepository extends JpaRepository<CounterpartySnapshot, CounterpartySnapshot.Key> {
}
