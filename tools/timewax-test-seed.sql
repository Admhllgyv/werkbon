-- Isolated synthetic preview fixtures only. Never run on a production database.
-- Enter the exact test database name from hPanel before executing.
SET @expected_test_db = 'REPLACE_WITH_EXACT_TEST_DB_NAME';
SET @tw_ok = COALESCE(DATABASE() = @expected_test_db
  AND @expected_test_db REGEXP '^u[0-9]+_timewax_test$', 0);
SET @tw_a = '7a000000000000000000000000000001';
SET @tw_b = '7a000000000000000000000000000002';
SET @tw_stamp = DATE_FORMAT(UTC_TIMESTAMP(), '%Y-%m-%dT%H:%i:%s.000Z');
START TRANSACTION;
-- Random-password scrypt hashes: no known or distributed login passwords.
INSERT INTO users (id, username, name, password_hash, role, created_at)
SELECT @tw_a, 'adm_timewax_test_a', 'ADM Test A',
 'scrypt$7V6eK9cEzLhrR8qBaFQ0pQ$SYi7Ge_tPxzRFyD2gZ83jyunigkYfkaLly5CbA7oKhg',
 'employee', @tw_stamp FROM DUAL WHERE @tw_ok = 1
ON DUPLICATE KEY UPDATE id = users.id;
INSERT INTO users (id, username, name, password_hash, role, created_at)
SELECT @tw_b, 'adm_timewax_test_b', 'ADM Test B',
 'scrypt$lQIAEqOOEBTZN0U5mDUKpw$u0oMwUWh-6is_aZmA2PKwHw8D7hhJzE-keKbrbY7WOA',
 'employee', @tw_stamp FROM DUAL WHERE @tw_ok = 1
ON DUPLICATE KEY UPDATE id = users.id;
-- Synthetic grants only; never grant a real account or overwrite an existing grant.
INSERT INTO timewax_access (user_id, source_hash, updated_at)
SELECT u.id, SHA2(CONCAT('["timewax-reviewed-browser-pilot-v1","',u.id,'"]'),256), @tw_stamp
FROM users u
WHERE @tw_ok = 1 AND u.active = 1 AND u.role = 'employee'
AND ((u.id = @tw_a AND u.username = 'adm_timewax_test_a' AND u.name = 'ADM Test A'
      AND u.password_hash = 'scrypt$7V6eK9cEzLhrR8qBaFQ0pQ$SYi7Ge_tPxzRFyD2gZ83jyunigkYfkaLly5CbA7oKhg')
  OR (u.id = @tw_b AND u.username = 'adm_timewax_test_b' AND u.name = 'ADM Test B'
      AND u.password_hash = 'scrypt$lQIAEqOOEBTZN0U5mDUKpw$u0oMwUWh-6is_aZmA2PKwHw8D7hhJzE-keKbrbY7WOA'))
ON DUPLICATE KEY UPDATE user_id = timewax_access.user_id;
COMMIT;
SELECT @tw_ok AS test_database_ok;
SELECT u.username, u.role, u.active,
  COALESCE(t.source_hash = SHA2(CONCAT('["timewax-reviewed-browser-pilot-v1","',u.id,'"]'),256),0) AS timewax_permission
FROM users u LEFT JOIN timewax_access t ON t.user_id=u.id
WHERE @tw_ok=1 AND u.id IN (@tw_a,@tw_b) ORDER BY u.username;
