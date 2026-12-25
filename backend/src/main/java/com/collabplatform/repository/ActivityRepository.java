
package com.collabplatform.repository;

import com.collabplatform.entity.Activity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ActivityRepository extends JpaRepository<Activity, Long> {

    List<Activity> findByProjectIdOrderByCreatedAtDesc(Long projectId);

    @Modifying
    @Query("UPDATE Activity a SET a.task = null WHERE a.task.id = :taskId")
    void detachTaskFromActivities(@Param("taskId") Long taskId);
}
