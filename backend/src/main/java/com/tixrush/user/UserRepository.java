package com.tixrush.user;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

import java.util.Optional;

/**
 * "Derived queries": Spring Data reads the method NAME and writes the SQL.
 *   findByEmail   -> select ... from users where email = ?
 *   existsByEmail -> select count/exists ... where email = ?
 */
public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    List<User> findByRoleOrderByEmail(Role role);

    /** Changes a user's role, but only if it's currently `from`. 1 = changed. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update User u set u.role = :to where u.id = :id and u.role = :from")
    int changeRole(@Param("id") Long id, @Param("from") Role from, @Param("to") Role to);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update User u set u.passwordHash = :hash where u.id = :id")
    int updatePassword(@Param("id") Long id, @Param("hash") String passwordHash);

    /**
     * Creates the user unless the email exists already, in ONE statement. Several copies of the backend
     * starting at the same moment can all call this: one inserts, the others do nothing (no error).
     * 1 = created, 0 = it was there already.
     */
    @Modifying
    @Query(value = """
            insert into users (email, password_hash, role, created_at)
            values (:email, :hash, :role, now())
            on conflict (email) do nothing
            """, nativeQuery = true)
    int insertIfAbsent(@Param("email") String email, @Param("hash") String passwordHash, @Param("role") String role);
}
