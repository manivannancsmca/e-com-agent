// The assistant remembers a conversation by its session id, which the browser chooses.
// We keep one id per user in localStorage, so the conversation continues after a page refresh.

function storageKey(userId) {
  return `ecom.chatSession.${userId}`;
}

/** Returns the user's current conversation id, creating one the first time. */
export function getChatSessionId(userId) {
  const savedId = localStorage.getItem(storageKey(userId));
  return savedId || startNewChatSession(userId);
}

/** Creates and saves a new conversation id, e.g. "3b241101-e2bb-4255-8caf-4136c566a962". */
export function startNewChatSession(userId) {
  // crypto.randomUUID() needs https or localhost, which is always the case for this app.
  const newId = crypto.randomUUID();
  localStorage.setItem(storageKey(userId), newId);
  return newId;
}
