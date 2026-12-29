# Shopfront

A small product catalog and ordering app built with Java and Spring Boot. The customer storefront is served from the backend and is designed to run inside Telegram as a Mini App. A Telegram bot handles product management and sends new orders to the shop administrator.

## Current features

- Product catalog with categories, product images, stock status, and prices.
- Product details and a multi-item shopping cart.
- Order creation with customer name, phone number, note, and item quantities.
- Telegram notifications for the administrator and (when the Telegram user is linked) the customer.
- Telegram bot commands for adding products and managing price, stock, and visibility.
- PostgreSQL persistence and Flyway database migrations.

The current seed migration creates an example shop called **Aroma Parfum**. For another shop, add a new Flyway migration rather than editing migrations that may already have run on a deployed database.

## Technology

- Java 21
- Spring Boot 4.1.1
- Spring Data JPA / Hibernate
- PostgreSQL
- Flyway
- Telegram Bots Java library
- Static HTML, CSS, and JavaScript storefront in `src/main/resources/static/index.html`

## Requirements

- JDK 21
- PostgreSQL
- A Telegram bot token from BotFather
- Maven is optional; the repository includes the Maven wrapper

## Run locally

Create a PostgreSQL database (for example, `shopfront`) and set the required environment variables before starting the application.

PowerShell example:

```powershell
$env:DB_NAME = "shopfront"
$env:DB_USER = "postgres"
$env:DB_PASS = "your-local-database-password"
$env:BOT_TOKEN = "your-telegram-bot-token"
$env:BOT_WEBAPP_URL = "https://your-domain.example"
$env:BOT_USERNAME = "your_bot_username"
$env:SHOP_SLUG = "aroma"
.\mvnw.cmd spring-boot:run
```

The app connects to PostgreSQL at `localhost:5432`. On first startup, Flyway applies the migrations and seeds the example shop. Open `http://localhost:8080` to view the storefront.

Never commit real bot tokens, database passwords, or other credentials. Supply them through environment variables on the development machine and server.

## Deploy to Railway

Railway can detect this Maven/Spring Boot project and build it with Railpack. The app reads Railway's injected `PORT` value and uses `8080` as the local default. Railway's PostgreSQL service is private by default; connect to it through Railway reference variables rather than a public database URL.

1. Push the project to GitHub and create a Railway project from the `shopfront` repository.
2. Add a PostgreSQL service to the same Railway environment. If you use a different service name, replace `Postgres` below with that exact name.
3. In the Spring Boot service's Variables tab, add these variables:

```text
DB_HOST=${{Postgres.PGHOST}}
DB_PORT=${{Postgres.PGPORT}}
DB_NAME=${{Postgres.PGDATABASE}}
DB_USER=${{Postgres.PGUSER}}
DB_PASS=${{Postgres.PGPASSWORD}}
BOT_TOKEN=your-telegram-bot-token
BOT_USERNAME=your_bot_username
BOT_WEBAPP_URL=https://${{RAILWAY_PUBLIC_DOMAIN}}
SHOP_SLUG=aroma
```

4. Generate a public domain for the Spring Boot service. Railway supplies `RAILWAY_PUBLIC_DOMAIN`; the `BOT_WEBAPP_URL` reference above turns it into the HTTPS URL used by the bot's `/start` button.
5. Deploy the service. On the first successful start, Flyway creates the schema and seeds the example shop.

Do not commit bot or database credentials. Keep the Spring Boot service running so its Telegram long-polling bot can receive updates. In the service's deployment settings, enable automatic deploys for the GitHub branch you use, or deploy each pushed commit manually.

## Telegram bot commands

- `/start` — show the shop greeting.
- `/help` — show the product caption format.
- `/list` — list recent products with management buttons.
- `/find <text>` — search products.
- `/admin` — claim the administrator chat if no administrator is configured yet.

To add a product, send a photo (or a photo album) with a caption in this format:

```text
Product name
650000
#category
Description
```

Use `kelishiladi` as the price text when the price should be agreed with the customer.

## API overview

- `GET /api/shop` — shop information and categories.
- `GET /api/products` — catalog, optionally filtered by `categoryId`.
- `GET /api/products/{id}` — product details.
- `POST /api/orders` — create an order.
- `GET /api/me?tgUserId=...` — return saved customer details for a Telegram user ID.

## Deployment notes

The application can run on a Hetzner VPS with Java 21 and PostgreSQL. Configure the same environment variables used locally and place the app behind an HTTPS reverse proxy for Telegram Mini App use.

The repository does not currently include a Docker Compose or systemd deployment setup. Set `BOT_WEBAPP_URL` to the public HTTPS URL of the app so `/start` can show the Mini App launch button. If the variable is blank, the bot replies that the catalog link is not configured.

For an initial deployment, set the intended administrator chat before sharing the bot. The current `/admin` command lets the first chat to claim an unconfigured shop become its administrator.
