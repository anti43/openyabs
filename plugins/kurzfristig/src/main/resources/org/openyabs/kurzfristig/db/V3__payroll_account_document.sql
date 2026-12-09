-- Annual payroll account (Lohnkonto) as a further kind of payroll record
ALTER TABLE short_term_entgeltunterlage DROP CONSTRAINT ck_stu_type;
ALTER TABLE short_term_entgeltunterlage ADD CONSTRAINT ck_stu_type CHECK (document_type IN ('PERSONALFRAGEBOGEN','STATUS_PROOF','CONTRACT','TIME_SHEET','PAYSLIP','DEUEV_RECEIPT','PAYROLL_ACCOUNT'));
