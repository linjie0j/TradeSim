package com.tradesim.order.controller;

import com.tradesim.exception.BusinessException;
import com.tradesim.order.service.OrderReleaseService;
import com.tradesim.order.service.OrderRules;
import com.tradesim.order.service.OrderService;
import com.tradesim.order.vo.OrderViews.*;
import com.tradesim.pojo.Result;
import com.tradesim.user.auth.RequestAuthHelper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import static com.tradesim.enums.ErrorCode.*;
import static com.tradesim.order.service.OrderRules.*;

@RestController
@RequestMapping(value="/api/v1/orders", produces="application/json")
@RequiredArgsConstructor
public class OrderController {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).build();
    private static final Set<String> FILTERS = Set.of("page", "pageSize", "status", "side", "startDate", "endDate");
    private final RequestAuthHelper auth;
    private final OrderService orders;
    private final OrderReleaseService release;

    @PostMapping(value="/preview", consumes="application/json")
    public ResponseEntity<Result<Preview>> preview(HttpServletRequest req, @RequestBody byte[] body) {
        return success(200, orders.preview(user(req), parse(body,false)));
    }

    @PostMapping(consumes="application/json")
    public ResponseEntity<Result<Order>> submit(HttpServletRequest req, @RequestBody byte[] body) {
        long user = user(req);
        long expected = id(header(req, "X-Expected-Account-Id"), VALIDATION_FAILED);
        String key = header(req, "Idempotency-Key");
        var input = parse(body,false);
        var result = retry(() -> orders.submit(user, expected, key, input));
        return success(result.created() ? 201 : 200, result.order());
    }

    @PostMapping(value="/sell/preview", consumes="application/json")
    public ResponseEntity<Result<OrderService.SellPreview>> sellPreview(HttpServletRequest req,@RequestBody byte[] body) {
        return success(200,orders.sellPreview(user(req),parse(body,true)));
    }

    @PostMapping(value="/sell", consumes="application/json")
    public ResponseEntity<Result<Order>> sell(HttpServletRequest req,@RequestBody byte[] body) {
        long user=user(req);
        long expected=id(header(req,"X-Expected-Account-Id"),VALIDATION_FAILED);
        String key=header(req,"Idempotency-Key");
        var input=parse(body,true);
        var result=retry(()->orders.submit(user,expected,key,input));
        return success(result.created()?201:200,result.order());
    }

    @GetMapping
    public ResponseEntity<Result<Page>> list(HttpServletRequest req) {
        long user = auth.requireUserId(req);
        req.getParameterMap().forEach((name, values) ->
                check(FILTERS.contains(name) && values.length == 1, VALIDATION_FAILED));
        int page = number(req.getParameter("page"), 1, Integer.MAX_VALUE);
        int size = number(req.getParameter("pageSize"), 20, 100);
        String status = req.getParameter("status");
        check(status == null || Set.of("PENDING", "FILLED", "CANCELED", "EXPIRED").contains(status), VALIDATION_FAILED);
        LocalDate start = date(req.getParameter("startDate"));
        LocalDate end = date(req.getParameter("endDate"));
        check(start == null || end == null || !start.isAfter(end), VALIDATION_FAILED);
        String side=req.getParameter("side");
        check(side==null || Set.of("BUY","SELL").contains(side),VALIDATION_FAILED);
        return success(200, orders.list(user, page, size, status, start, end,side));
    }

    @GetMapping("/{orderId}")
    public ResponseEntity<Result<Order>> detail(HttpServletRequest req, @PathVariable String orderId) {
        return success(200, orders.detail(user(req), id(orderId, VALIDATION_FAILED)));
    }

    @PostMapping("/{orderId}/cancel")
    public ResponseEntity<Result<Order>> cancel(HttpServletRequest req, @PathVariable String orderId)
            throws java.io.IOException {
        long user = user(req);
        check(req.getInputStream().read() == -1, VALIDATION_FAILED);
        long order = id(orderId, VALIDATION_FAILED);
        return success(200, retry(() -> release.cancel(user, order)));
    }

    private long user(HttpServletRequest req) {
        check(req.getQueryString() == null || req.getQueryString().isEmpty(), VALIDATION_FAILED);
        return auth.requireUserId(req);
    }

    private static String header(HttpServletRequest req, String name) {
        var values = req.getHeaders(name);
        check(values.hasMoreElements(), VALIDATION_FAILED);
        String value = values.nextElement();
        check(!values.hasMoreElements(), VALIDATION_FAILED);
        return value;
    }

    private static Input parse(byte[] body, boolean sell) {
        JsonNode tree;
        try {
            tree = JSON.readTree(body);
        } catch (JacksonException e) {
            throw new BusinessException(INVALID_JSON, e);
        }
        check(tree != null && tree.isObject(), INVALID_JSON);
        var security = tree.path("securityId");
        var price = tree.path("orderPrice");
        var quantity = tree.path("orderQuantity");
        check(tree.size() == 3 && tree.hasNonNull("securityId") && tree.hasNonNull("orderPrice")
                && tree.hasNonNull("orderQuantity"), VALIDATION_FAILED);
        check(security.isString() && price.isString() && quantity.isIntegralNumber(), INVALID_JSON);
        check(quantity.canConvertToInt(), INVALID_ORDER_QUANTITY);
        return OrderRules.input(security.asString(), price.asString(), quantity.asInt(),sell);
    }

    private static int number(String value, int fallback, int max) {
        if (value == null) return fallback;
        long parsed = id(value, VALIDATION_FAILED);
        check(parsed <= max, VALIDATION_FAILED);
        return (int) parsed;
    }

    private static LocalDate date(String text) {
        if (text == null) return null;
        check(text.matches("[1-9][0-9]{3}-[0-9]{2}-[0-9]{2}"), VALIDATION_FAILED);
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw new BusinessException(VALIDATION_FAILED);
        }
    }

    // Only retry after the transactional proxy has rolled the complete operation back.
    private static <T> T retry(Supplier<T> operation) {
        for (int attempt = 0; ; attempt++) {
            try {
                return operation.get();
            } catch (PessimisticLockingFailureException e) {
                if (attempt == 2) throw e;
                try {
                    Thread.sleep(ThreadLocalRandom.current().nextLong(10, 51));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new BusinessException(SERVICE_UNAVAILABLE, interrupted);
                }
            }
        }
    }

    private static <T> ResponseEntity<Result<T>> success(int status, T value) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(Result.success(value));
    }
}
