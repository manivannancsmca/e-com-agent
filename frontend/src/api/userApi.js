// User service: the signed-in user's profile.
import { httpClient } from './httpClient.js';

/** Returns { id, email, fullName, roles, enabled, createdAt } of the signed-in user. */
export function getMyProfile() {
  return httpClient.get('/users/me');
}

/** Changes the signed-in user's name and returns the updated profile. */
export function updateMyProfile(fullName) {
  return httpClient.put('/users/me', { fullName });
}

// ---- User administration (ADMIN only) ----

/** One page of all users, by id. Returns { content: [user, ...], page, size, totalElements, totalPages }. */
export function getUsers({ page = 0, size = 20 } = {}) {
  return httpClient.get('/users', { params: { page, size } });
}

/** One user: { id, email, fullName, roles, enabled, createdAt }. Admins and supervisors only. */
export function getUser(userId) {
  return httpClient.get(`/users/${userId}`);
}

/**
 * Replaces all roles of a user, e.g. ['CUSTOMER', 'SUPERVISOR']. Returns the updated user.
 * The backend refuses to remove your own ADMIN role.
 */
export function updateUserRoles(userId, roles) {
  return httpClient.put(`/users/${userId}/roles`, { roles });
}

/**
 * Enables or disables an account. A disabled user cannot sign in. Returns the updated user.
 * The backend refuses to disable your own account.
 */
export function setUserEnabled(userId, enabled) {
  return httpClient.patch(`/users/${userId}/status`, { enabled });
}
