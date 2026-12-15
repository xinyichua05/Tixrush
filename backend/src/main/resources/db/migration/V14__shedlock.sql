-- ShedLock: with several copies of the backend, each scheduled job (e.g. the 30-second Stripe payment
-- check) must run on only ONE copy at a time. A copy takes the job's row here before running it:
--   locked_at / lock_until  when it took the lock, and until when it holds it (database time, so copies
--                           with slightly different clocks still agree)
--   locked_by               which copy has it (its hostname), handy when reading this table
CREATE TABLE shedlock (
    name       VARCHAR(64)  NOT NULL PRIMARY KEY,
    lock_until TIMESTAMPTZ  NOT NULL,
    locked_at  TIMESTAMPTZ  NOT NULL,
    locked_by  VARCHAR(255) NOT NULL
);
