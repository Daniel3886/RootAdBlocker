ALTER TABLE domain_rules
    ADD COLUMN version BIGINT
        DEFAULT 0 NOT NULL;