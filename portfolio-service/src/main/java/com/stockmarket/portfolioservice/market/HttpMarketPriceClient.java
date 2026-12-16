package com.stockmarket.portfolioservice.market;

import com.stockmarket.portfolioservice.error.PortfolioException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Consulta {@code GET /api/v1/market/quotes?symbols=...} del Market Service (contrato Market → Portfolio) reenviando
 * el JWT del usuario: ambos servicios validan el mismo emisor, {@code iss} y {@code aud}. Cualquier fallo (caída,
 * tiempo agotado, error HTTP o símbolo sin precio) se informa como 503 {@code MARKET_UNAVAILABLE}.
 */
public class HttpMarketPriceClient implements MarketPriceClient {

    private static final Logger log = LoggerFactory.getLogger(HttpMarketPriceClient.class);
    private static final ParameterizedTypeReference<List<MarketQuote>> QUOTES = new ParameterizedTypeReference<>() {
    };

    private final RestClient rest;

    public HttpMarketPriceClient(RestClient rest) {
        this.rest = rest;
    }

    @Override
    public Map<String, MarketQuote> currentPrices(Collection<String> symbols) {
        if (symbols.isEmpty()) {
            return Map.of();
        }
        List<MarketQuote> quotes;
        try {
            quotes = rest.get()
                    .uri(uri -> uri.path("/api/v1/market/quotes").queryParam("symbols", String.join(",", symbols)).build())
                    .headers(this::relayToken)
                    .retrieve()
                    .body(QUOTES);
        } catch (RestClientResponseException e) {
            log.warn("Market Service respondió {} al pedir {}", e.getStatusCode(), symbols);
            throw PortfolioException.marketUnavailable("respondió HTTP " + e.getStatusCode().value());
        } catch (RestClientException e) {
            log.warn("Market Service no disponible: {}", e.getMessage());
            throw PortfolioException.marketUnavailable("sin respuesta");
        }

        Map<String, MarketQuote> bySymbol = new LinkedHashMap<>();
        if (quotes != null) {
            quotes.forEach(q -> bySymbol.put(q.symbol(), q));
        }
        for (String symbol : symbols) {
            MarketQuote quote = bySymbol.get(symbol);
            if (quote == null || quote.currentPrice() == null) {
                throw PortfolioException.marketUnavailable("no devolvió precio para '" + symbol + "'");
            }
        }
        return bySymbol;
    }

    @Override
    public String source() {
        return "MARKET_SERVICE";
    }

    private void relayToken(HttpHeaders headers) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwt) {
            headers.setBearerAuth(jwt.getToken().getTokenValue());
        }
    }
}
