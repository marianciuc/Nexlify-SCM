-- WS-3 Task 13 fix: the state of a direct invoice a stored PDF was rendered from (KSeF status, KSeF number, error
-- code). A stored PDF is served only while the invoice is still in that state, otherwise it is drawn again. NULL for
-- every other document and for marketplace PDFs (served as stored).
ALTER TABLE invoice_documents ADD COLUMN rendered_from VARCHAR(255);
