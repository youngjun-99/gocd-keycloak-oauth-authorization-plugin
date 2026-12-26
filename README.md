# Keycloak login for GoCD

A GoCD authorization plugin that logs users in with Keycloak (OpenID Connect) and assigns GoCD roles based on their
Keycloak groups or e-mail addresses.

| | |
|---|---|
| GoCD | 23.2.0 or newer on Java 17+, tested end to end with 23.2.0 and 26.2.0 |
| Keycloak | 17 or newer, tested end to end with 26.8.4. Older servers work if the endpoint ends in `/auth` |

## Install

Copy `keycloak-oauth-authorization-plugin-<version>.jar` to `plugins/external` in the GoCD server's directory and restart
the server. Remove the jar of any previous version.

## Set up Keycloak

1. Create an **OpenID Connect** client with **Client authentication** on and **Standard flow** enabled.
2. Set its **Valid redirect URI** to `https://<your GoCD>/go/plugin/cd.go.authorization.keycloak/authenticate`.
3. Create a client scope named **`groups`** with a **Group Membership** mapper: token claim name `groups`,
   *Add to userinfo* on. Add the scope to the client as *Optional* or *Default*.

   This is required even if you do not use groups: the plugin requests the scope, and Keycloak rejects logins that
   request a scope the client does not have (`invalid_scope`).
4. Make sure every user has an e-mail address. It becomes the GoCD username.

[`gocd/setup-keycloak.sh`](gocd/setup-keycloak.sh) does all of this with `kcadm.sh`.

## Configure GoCD

Under **Admin → Authorization Configuration**, add a configuration for *Keycloak oauth authorization plugin*:

| Property | Value |
|---|---|
| `KeycloakEndpoint` | Base URL of Keycloak, such as `https://auth.example.com`. GoCD and the users' browsers must both be able to reach it |
| `KeycloakRealm` | Name of the realm |
| `ClientId`, `ClientSecret` | The client created above |

**Check connection** verifies that the endpoint is reachable and serves the realm. It cannot verify the client ID and
secret; those are first used when somebody logs in.

> Until a system administrator is configured, everybody who logs in to GoCD is one.

Then create roles under **Admin → Role Configuration** with type *Plugin Role*:

| Property | Value |
|---|---|
| `Groups` | Comma-separated group names, exactly as they are in the `groups` claim: `/admins` if the mapper's *Full group path* is on, `admins` if it is off |
| `Users` | Comma-separated e-mail addresses, in any case |

## Good to know

- GoCD re-authenticates sessions every 30 minutes, at which point changed groups take effect and users who were disabled
  or logged out in Keycloak lose access. This uses the same refresh token each time, so if the realm has *Revoke Refresh
  Token* enabled, users have to log in again after the second time.
- GoCD's personal access tokens do not work for users of this plugin, and users cannot be searched for in GoCD.
- For debug logs, start GoCD with `-Dplugin.cd.go.authorization.keycloak.log.level=debug`. Tokens are never logged.

## Upgrading to 4.0

The plugin ID and all property names are unchanged, so existing configurations keep working. Note that

- GoCD 23.2.0 is now the minimum version;
- **Check connection** now really contacts Keycloak, instead of always succeeding;
- the endpoint must be a complete URL including `http://` or `https://`.

## Develop

```shell
./gradlew build     # compiles, runs the unit tests and builds build/libs/*.jar
./gradlew e2eTest   # needs Docker
```

`e2eTest` starts GoCD, Keycloak and Chromium in containers, installs the plugin and logs in through the browser. Other
versions can be tested with `-PgocdVersion=26.1.0` and `-PkeycloakVersion=26.8.4`. Screenshots and logs are written to
`build/reports/e2e`.

To try the plugin by hand, map `keycloak` to `127.0.0.1` in your hosts file, run `make start` in [`gocd`](gocd), and
`make setup` once Keycloak is up. GoCD is at <http://localhost:8153>; configure it with endpoint `http://keycloak:8080`,
realm `gocd`, client `gocd` and secret `gocd-secret`. The users are `alice`, `bob` and `carol`, with their names as
passwords.

## License

[Apache License 2.0](LICENSE)
