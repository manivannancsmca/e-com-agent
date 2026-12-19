-- LABELLED SAMPLE REFUND RULES (agreed for development, see docs/00-implementation-plan.md, section 4).
-- They mirror the sample policy documents in sample-data/policies. When a policy document gets a new version,
-- update the matching rows here too: until then, refunds under that rule are sent to a supervisor instead of
-- being approved automatically (the refund service checks that the named version is still ACTIVE).
--
-- The automatic-approval LIMIT is not here: it is configuration (refund.auto-approval-limits in application.yml).

INSERT INTO refund_rules (category_code, returnable, return_window_days, supervisor_review, review_note,
                          policy_document_key, policy_version, description, updated_at) VALUES
  ('default',           TRUE,  30,   FALSE, NULL,
   'general-returns',      '2.0', 'General rule: 30 days from delivery', NOW(6)),
  ('electronics',       TRUE,  15,   FALSE, NULL,
   'electronics-returns',  '1.0', 'Electronics: 15 days from delivery', NOW(6)),
  ('software',          TRUE,  30,   TRUE,
   'Only unopened software can be refunded. Check that the item is unopened before approving.',
   'non-returnable-items', '1.0', 'Software: 30 days, unopened only (checked by a supervisor)', NOW(6)),
  ('gift-cards',        FALSE, NULL, FALSE, NULL,
   'non-returnable-items', '1.0', 'Gift cards cannot be refunded', NOW(6)),
  ('digital-downloads', FALSE, NULL, FALSE, NULL,
   'non-returnable-items', '1.0', 'Digital downloads cannot be refunded', NOW(6));
