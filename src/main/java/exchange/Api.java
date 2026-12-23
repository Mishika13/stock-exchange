package exchange;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class Api {
    record Login(String username, String password) {}
    record NewOrder(String symbol, Engine.Side side, long price, long quantity) {}

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final JwtEncoder jwt;
    private final BCryptPasswordEncoder passwords;
    private Engine engine; // null means: rebuild from the database

    public Api(JdbcTemplate db, TransactionTemplate tx, JwtEncoder jwt, BCryptPasswordEncoder passwords) {
        this.db = db; this.tx = tx; this.jwt = jwt; this.passwords = passwords;
    }

    private Engine engine() {
        if (engine == null) {
            var e = new Engine();
            db.query("SELECT * FROM orders WHERE status='OPEN' ORDER BY id", rs -> {
                e.restore(new Engine.Order(rs.getLong("id"), rs.getLong("user_id"), rs.getString("symbol"),
                    Engine.Side.valueOf(rs.getString("side")), rs.getLong("price"), rs.getLong("remaining")));
            });
            engine = e;
        }
        return engine;
    }

    private static ResponseStatusException bad(HttpStatus s, String m) { return new ResponseStatusException(s, m); }

    @PostMapping("/auth/register")
    public void register(@RequestBody Login l) {
        if (l.username() == null || !l.username().matches("\\w{3,30}")
                || l.password() == null || l.password().length() < 8 || l.password().length() > 72)
            throw bad(HttpStatus.BAD_REQUEST, "Username 3-30 characters, password 8-72");
        try {
            db.update("INSERT INTO users(username, password_hash) VALUES (?,?)",
                l.username(), passwords.encode(l.password()));
        } catch (DuplicateKeyException e) {
            throw bad(HttpStatus.CONFLICT, "Username taken");
        }
    }

    @PostMapping("/auth/login")
    public Map<String, String> login(@RequestBody Login l) {
        var rows = db.queryForList("SELECT id, password_hash FROM users WHERE username=?", l.username());
        if (rows.isEmpty() || l.password() == null
                || !passwords.matches(l.password(), (String) rows.get(0).get("password_hash")))
            throw bad(HttpStatus.UNAUTHORIZED, "Wrong username or password");
        var claims = JwtClaimsSet.builder().subject(rows.get(0).get("id").toString())
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(3600)).build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return Map.of("token", jwt.encode(JwtEncoderParameters.from(header, claims)).getTokenValue());
    }

    @PostMapping("/orders")
    public synchronized Map<String, Object> place(@RequestBody NewOrder n, Authentication who) {
        if (n.symbol() == null || !n.symbol().matches("[A-Z]{1,10}") || n.side() == null
                || n.price() < 0 || n.price() > 1_000_000_000L || n.quantity() <= 0 || n.quantity() > 1_000_000)
            throw bad(HttpStatus.BAD_REQUEST, "Check symbol, side, price (paise, 0 = market) and quantity");
        long user = Long.parseLong(who.getName());
        Engine e = engine();
        try {
            return tx.execute(status -> {
                var keys = new GeneratedKeyHolder();
                db.update(c -> {
                    PreparedStatement p = c.prepareStatement(
                        "INSERT INTO orders(user_id,symbol,side,price,remaining,status) VALUES (?,?,?,?,?,'OPEN')",
                        Statement.RETURN_GENERATED_KEYS);
                    p.setLong(1, user); p.setString(2, n.symbol()); p.setString(3, n.side().name());
                    p.setLong(4, n.price()); p.setLong(5, n.quantity());
                    return p;
                }, keys);
                var order = new Engine.Order(keys.getKey().longValue(), user, n.symbol(), n.side(), n.price(), n.quantity());
                var trades = e.submit(order);
                for (var t : trades) {
                    db.update("INSERT INTO trades(buy_order_id,sell_order_id,price,quantity) VALUES (?,?,?,?)",
                        t.buyOrderId(), t.sellOrderId(), t.price(), t.quantity());
                    long other = n.side() == Engine.Side.BUY ? t.sellOrderId() : t.buyOrderId();
                    // status is set first: MySQL applies assignments left to right
                    db.update("UPDATE orders SET status=IF(remaining=?,'FILLED','OPEN'), remaining=remaining-? WHERE id=?",
                        t.quantity(), t.quantity(), other);
                }
                String state = order.remaining == 0 ? "FILLED" : n.price() == 0 ? "CANCELLED" : "OPEN";
                db.update("UPDATE orders SET remaining=?, status=? WHERE id=?", order.remaining, state, order.id);
                return Map.of("orderId", order.id, "status", state, "trades", trades);
            });
        } catch (RuntimeException ex) {
            engine = null; // the database rolled back, so reload memory from it
            throw ex;
        }
    }

    @DeleteMapping("/orders/{id}")
    public synchronized void cancel(@PathVariable long id, Authentication who) {
        if (!engine().cancel(id, Long.parseLong(who.getName())))
            throw bad(HttpStatus.NOT_FOUND, "No open order of yours with that id");
        try {
            db.update("UPDATE orders SET status='CANCELLED' WHERE id=?", id);
        } catch (RuntimeException ex) {
            engine = null;
            throw ex;
        }
    }

    @GetMapping("/book/{symbol}")
    public synchronized Object book(@PathVariable String symbol) { return engine().snapshot(symbol); }
}
