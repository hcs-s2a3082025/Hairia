CREATE TABLE customer_treatment_histories (
    history_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id BIGINT NOT NULL REFERENCES customers (customer_id),
    treatment_type VARCHAR(30) NOT NULL
        CHECK (treatment_type IN ('CUT', 'COLOR', 'BLEACH', 'PERM', 'STRAIGHTENING', 'TREATMENT', 'OTHER')),
    treatment_date DATE NOT NULL,
    times_performed SMALLINT NOT NULL CHECK (times_performed BETWEEN 1 AND 100),
    notes TEXT NOT NULL DEFAULT '',
    created_by_user_id BIGINT NOT NULL REFERENCES users (user_id),
    customer_entered BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_customer_treatment_histories_customer
    ON customer_treatment_histories (customer_id, treatment_date DESC);
