// Keeps the login token in the browser's localStorage, so a page refresh keeps the user signed in.
//
// Security note: any JavaScript running on this page can read localStorage. That is one more reason to
// never use dangerouslySetInnerHTML or add untrusted scripts. The token also expires by itself (60 minutes).

const STORAGE_KEY = 'ecom.session';

/** Saves the token from the login response. `expiresInSeconds` is the `expiresIn` field of that response. */
export function saveSession(accessToken, expiresInSeconds) {
  const session = {
    accessToken,
    expiresAt: Date.now() + expiresInSeconds * 1000,
  };
  localStorage.setItem(STORAGE_KEY, JSON.stringify(session));
}

/** Returns the saved token, or null when there is none or it has expired. */
export function getAccessToken() {
  const session = readSession();
  if (session && Date.now() < session.expiresAt) {
    return session.accessToken;
  }
  clearSession(); // missing, damaged or expired
  return null;
}

export function clearSession() {
  localStorage.removeItem(STORAGE_KEY);
}

function readSession() {
  try {
    return JSON.parse(localStorage.getItem(STORAGE_KEY));
  } catch {
    return null; // the saved value is not valid JSON
  }
}
