import { createContext, useContext, useEffect, useState } from 'react';
import { login as loginRequest } from '../api/authApi.js';
import { getMyProfile } from '../api/userApi.js';
import { clearSession, getAccessToken, saveSession } from '../utils/tokenStorage.js';

// Who is signed in, shared with every component. Read it with:  const { user } = useAuth();
const AuthContext = createContext(null);

export function AuthProvider({ children }) {
  // The signed-in user ({ id, email, fullName, roles, ... }), or null when nobody is signed in.
  const [user, setUser] = useState(null);
  // True while we check a token saved by an earlier visit.
  const [isLoading, setIsLoading] = useState(true);

  // When the app opens, sign the user in again if a valid token was saved.
  useEffect(() => {
    let isCancelled = false;

    async function restoreSession() {
      if (getAccessToken()) {
        try {
          const profile = await getMyProfile();
          if (!isCancelled) {
            setUser(profile);
          }
        } catch {
          clearSession(); // the token is no longer accepted: start signed out
        }
      }
      if (!isCancelled) {
        setIsLoading(false);
      }
    }

    restoreSession();

    return () => {
      isCancelled = true;
    };
  }, []);

  async function login(email, password) {
    const token = await loginRequest(email, password);
    saveSession(token.accessToken, token.expiresIn);
    // The token holds no name or email, so we ask the user service who this is.
    const profile = await getMyProfile();
    setUser(profile);
  }

  function logout() {
    clearSession();
    setUser(null);
  }

  /** Use after the profile changed, so every component shows the new values. */
  function updateUser(profile) {
    setUser(profile);
  }

  /** hasRole(ROLES.ADMIN) is true when the signed-in user has that role. */
  function hasRole(role) {
    return Boolean(user && user.roles.includes(role));
  }

  const value = { user, isLoading, login, logout, updateUser, hasRole };
  return <AuthContext value={value}>{children}</AuthContext>;
}

export function useAuth() {
  return useContext(AuthContext);
}
