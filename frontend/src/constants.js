// Fixed values shared by several files. They match the backend; change them together with it.

/** Role names exactly as the backend sends them (GET /api/v1/users/me returns them in `roles`). */
export const ROLES = {
  CUSTOMER: 'CUSTOMER',
  SUPERVISOR: 'SUPERVISOR',
  ADMIN: 'ADMIN',
};

/** Roles an administrator can give to a user, in the order they are shown. */
export const ASSIGNABLE_ROLES = [ROLES.CUSTOMER, ROLES.SUPERVISOR, ROLES.ADMIN];

// Formats the inventory service accepts (used in the `pattern` attribute of form fields).
// The browser then explains a wrong value before anything is sent. Upper case is added before sending.
export const SKU_PATTERN = '[A-Za-z0-9\\-]{3,40}';
export const CATEGORY_CODE_PATTERN = '[a-z0-9\\-]{2,50}';
export const CURRENCY_PATTERN = '[A-Za-z]{3}';

/** The order service accepts 1 to 10 pieces of each product in one order. */
export const MAX_QUANTITY_PER_PRODUCT = 10;

/** Every order status, for the filter on the orders page. */
export const ORDER_STATUSES = [
  'CREATED',
  'CONFIRMED',
  'PROCESSING',
  'SHIPPED',
  'DELIVERED',
  'CANCELLED',
  'REFUND_PENDING_APPROVAL',
  'REFUNDED',
];

/**
 * The fulfilment step an administrator can set next, by current order status.
 * Example: a CONFIRMED order can be moved to PROCESSING. Other statuses have no next step.
 */
export const NEXT_FULFILMENT_STATUS = {
  CONFIRMED: 'PROCESSING',
  PROCESSING: 'SHIPPED',
  SHIPPED: 'DELIVERED',
};

/** Order statuses in which a customer may ask for a refund. */
export const REFUNDABLE_ORDER_STATUSES = ['DELIVERED', 'REFUND_PENDING_APPROVAL'];

/** Statuses of a supervisor approval request. */
export const APPROVAL_STATUSES = ['PENDING', 'APPROVED', 'REJECTED'];

/** Statuses of a chat the AI assistant handed to a person (a case on the Escalations page). */
export const ESCALATION_STATUSES = ['OPEN', 'CLOSED'];

/** Why the AI assistant handed a chat to a person. The keys are the reasons the agent service sends. */
export const ESCALATION_REASONS = {
  MODEL_UNAVAILABLE: "The assistant's AI model was unavailable",
  SERVICE_UNAVAILABLE: 'A service the assistant needed was unavailable',
  POLICY_NOT_VERIFIED: 'The assistant could not verify the policy',
  UNRESOLVED: 'The assistant could not complete the request',
  CUSTOMER_REQUEST: 'The customer asked for a person',
};

/** Longest reply a supervisor can send to a customer about an escalated chat. */
export const MAX_ESCALATION_REPLY_LENGTH = 2000;

/** Longest message the AI assistant accepts. */
export const MAX_CHAT_MESSAGE_LENGTH = 2000;

/** Longest reason a customer can give for a refund. */
export const MAX_REFUND_REASON_LENGTH = 500;
