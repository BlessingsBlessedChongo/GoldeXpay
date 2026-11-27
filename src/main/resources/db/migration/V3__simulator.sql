-- The pretend network's own records.
--
-- A real network keeps these on its side; ours keeps them here so that a
-- restart does not make it forget who has paid. Nothing in the payment code
-- reads this table: it only ever asks the network over HTTP.
CREATE TABLE simulator_collection (
    external_id         text PRIMARY KEY,
    provider_ref        text        NOT NULL,
    payer               text        NOT NULL,
    amount              bigint      NOT NULL CHECK (amount > 0),
    callback_url        text        NOT NULL,
    status              text        NOT NULL,
    reason              text,
    confirmations_sent  integer     NOT NULL DEFAULT 0,
    created_at          timestamptz NOT NULL DEFAULT now()
);
