import { WebStorageStateStore } from 'oidc-client-ts'
import type { AuthProviderProps } from 'react-oidc-context'

const origin = window.location.origin

export const oidcConfig: AuthProviderProps = {
  authority: `${origin}/auth/realms/telehealth`,
  client_id: 'telehealth-web',
  redirect_uri: `${origin}/`,
  post_logout_redirect_uri: `${origin}/`,
  userStore: new WebStorageStateStore({ store: window.sessionStorage }),
  // Drop ?code=... from the address bar after sign-in.
  onSigninCallback: () => window.history.replaceState({}, document.title, window.location.pathname),
}
