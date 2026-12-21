-- ===========================================================================================================================
-- V185 (b439): a fee item may name the account it is paid into. Cavendish takes school fees into its NMB account and transport and
-- hostel into its CRDB account, so an invoice tells the payer the account its items belong to. Left empty (every institution so far),
-- an invoice shows all the institution's active payment channels, as before.
-- ===========================================================================================================================
ALTER TABLE fee_items
    ADD COLUMN payment_channel_id BIGINT REFERENCES payment_channels (id) ON DELETE SET NULL;
