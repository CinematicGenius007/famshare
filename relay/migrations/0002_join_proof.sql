-- Proof that a joining phone scanned the QR code. The relay stores it and cannot forge it.
ALTER TABLE devices ADD COLUMN proof TEXT;
