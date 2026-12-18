# Forma Backend CORS configuration

CORS is configured centrally through Spring Security and is controlled by environment variables.

## Configure the Angular origin

Add this to the backend `.env` file (the same file imported by `application.properties`):

```env
CORS_ALLOWED_ORIGINS=https://your-angular-domain.example
CORS_ALLOW_CREDENTIALS=false
```

Replace the example origin with the exact Angular frontend origin. Include the scheme (`https://` or `http://`) and a non-default port if present. Do not include a path or trailing slash.

Multiple origins are comma-separated:

```env
CORS_ALLOWED_ORIGINS=https://dashboard.example.com,https://admin.example.com
```

An empty value allows no browser origins. No localhost origin is enabled automatically.

## Vercel

Set `CORS_ALLOWED_ORIGINS` and `CORS_ALLOW_CREDENTIALS` under the Backend project's Environment Variables, then redeploy. The new values are picked up by the next deployment.

## Authentication and credentials

`CORS_ALLOW_CREDENTIALS=false` is the default and is appropriate for Forma's current bearer-JWT authentication (`Authorization: Bearer ...`). Keep it false for the current Angular integration. Only set it to true if cross-origin cookies are deliberately introduced; do not combine credentialed requests with wildcard origins.

CORS is not authentication or authorization. Existing JWT and role checks remain in place. Non-browser clients are not restricted by browser CORS policy.
