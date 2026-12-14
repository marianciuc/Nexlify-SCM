package com.marianciuc.nexifly.integration.importing;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ImportRowRepository extends JpaRepository<ImportRowEn, ImportRowEn.Key> {

    List<ImportRowEn> findByJobIdOrderByRowNo(Long jobId);

    List<ImportRowEn> findByJobIdAndStatusInOrderByRowNo(Long jobId, List<String> statuses);

    long countByJobId(Long jobId);

    @Query("select count(r) from ImportRowEn r where r.jobId = ?1 and r.errorCode = ?2")
    long countByJobIdAndErrorCode(Long jobId, String errorCode);
}
