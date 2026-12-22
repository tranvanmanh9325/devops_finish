import { WebStorageStateStore } from 'oidc-client-ts'
import type { AuthProviderProps } from 'react-oidc-context'

const origin = window.location.origin

export const oidcConfig: AuthProviderProps = {
  authority: `${origin}/auth/realms/telehealth`,
  client_id: 'telehealth-web',
  redirect_uri: `${origin}/`,
  post_logout_redirect_uri: `${origin}/`,
  userStore: new WebStorageStateStore({ store: window.sessionStorage }),
  // Go back to the page that asked for sign-in, without ?code=... in the address bar.
  onSigninCallback: (user) => {
    const returnTo = (user?.state as { returnTo?: string } | undefined)?.returnTo ?? '/'
    window.history.replaceState({}, document.title, returnTo)
    window.dispatchEvent(new PopStateEvent('popstate'))
  },
}
