# Public Cab Android Apps

Private monorepo for the separate Cab Customer and Cab Driver Android applications.

- Customer package: `online.publiccab.customer`
- Driver package: `online.publiccab.driver`
- Both use the existing Firebase project: `public-service-11054`

The source projects must be uploaded into the repository root as `customer/` and `driver/`. The root GitHub Actions workflow builds both debug APKs independently and publishes them as downloadable workflow artifacts.

Never commit service-account private keys, signing keystores/passwords, or customer/driver personal data. Firebase Android client configuration files (`app/google-services.json`) belong only in their matching app module.

See the source package README for current integration status and remaining release checks.
