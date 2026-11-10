package uk.ac.kcl.medtraj.api.project;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ProjectMembershipRepository extends JpaRepository<ProjectMembership, Long> {

    @Query("select m from ProjectMembership m where m.project.id = :projectId and m.user.id = :userId")
    Optional<ProjectMembership> findMembership(@Param("projectId") Long projectId, @Param("userId") Long userId);

    @Query("select m from ProjectMembership m join fetch m.user where m.project.id = :projectId order by m.user.username")
    List<ProjectMembership> findByProject(@Param("projectId") Long projectId);

    @Query("select m from ProjectMembership m join fetch m.project where m.user.id = :userId order by m.project.name")
    List<ProjectMembership> findByUser(@Param("userId") Long userId);

    @Query("select count(m) from ProjectMembership m where m.project.id = :projectId and m.role = :role")
    long countByRole(@Param("projectId") Long projectId, @Param("role") ProjectRole role);

    @Modifying
    @Query("delete from ProjectMembership m where m.project.id = :projectId")
    int deleteAllForProject(@Param("projectId") Long projectId);

    @Modifying
    @Query("delete from ProjectMembership m where m.user.id = :userId")
    int deleteAllForUser(@Param("userId") Long userId);
}
