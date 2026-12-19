// User service: sign-in and registration. These are the only calls that work without a token.
import { httpClient } from './httpClient.js';

/** Returns { accessToken, tokenType, expiresIn }. `expiresIn` is in seconds. */
export function login(email, password) {
  return httpClient.post('/auth/login', { email, password });
}

/** Creates a customer account and returns the new user. It does not sign the user in. */
export function register({ fullName, email, password }) {
  return httpClient.post('/auth/register', { fullName, email, password });
}
