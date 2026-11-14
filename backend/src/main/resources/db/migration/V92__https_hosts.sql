-- b100: HTTPS for every college address, started from the Msingi console. The server's certs.sh sync (every 5 minutes) reads the
-- addresses, checks that each points at the server, adds the ready ones to the Let's Encrypt certificate and writes back here.
CREATE TABLE https_hosts (
    host          VARCHAR(253) PRIMARY KEY,
    state         VARCHAR(16)  NOT NULL DEFAULT 'REQUESTED'
                  CHECK (state IN ('REQUESTED', 'DNS_ELSEWHERE', 'COVERED', 'FAILED')),
    detail        VARCHAR(500),
    points_to     VARCHAR(64),
    requested_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    checked_at    TIMESTAMPTZ,
    covered_at    TIMESTAMPTZ
);
COMMENT ON TABLE https_hosts IS 'Platform table (no institution): HTTPS state of each address, written by deploy/scripts/certs.sh sync';
-- every address CIMS already has is asked for; certs.sh marks those already on the certificate as covered
INSERT INTO https_hosts (host) SELECT lower(host) FROM tenant_domains ON CONFLICT DO NOTHING;
