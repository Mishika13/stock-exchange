# Stock Exchange Simulator
Java 21, Spring Boot, MySQL, JWT. Limit and market orders, price-time priority, partial fills, cancellation.
Prices are whole paise.

## Run
    export DB_PASSWORD='...' JWT_SECRET='at least 32 random characters'
    mvn test
    mvn spring-boot:run

## API
POST /auth/register and /auth/login, then send `Authorization: Bearer <token>` to
POST /orders, DELETE /orders/{id}, GET /book/{symbol}.

## Limits
Single instance, no balances or holdings, a user can trade with themselves.
Built with AI assistance.
