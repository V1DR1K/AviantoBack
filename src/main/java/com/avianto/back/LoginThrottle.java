package com.avianto.back;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * Frena el adivinado de contraseñas: cuenta los intentos fallidos por usuario e IP y por IP sola.
 * El conteo vive en memoria y se olvida 15 minutos después del último fallo.
 */
@Component
class LoginThrottle {
  static final int MAX_PER_USER = 5;
  static final int MAX_PER_IP = 30;
  private final Cache<String, Integer> failures;

  @Autowired LoginThrottle() { this(Ticker.systemTicker()); }
  LoginThrottle(Ticker ticker) {
    this.failures = Caffeine.newBuilder().expireAfterWrite(Duration.ofMinutes(15)).maximumSize(10_000).ticker(ticker).build();
  }

  <T> T attempt(String username, String ip, Supplier<T> login) {
    String ipKey = "ip:" + ip;
    String userKey = "user:" + username.trim().toLowerCase(Locale.ROOT) + "@" + ip;
    if (count(userKey) >= MAX_PER_USER || count(ipKey) >= MAX_PER_IP) throw new BusinessException(429, "Demasiados intentos fallidos. Esperá 15 minutos y volvé a probar.");
    try {
      T result = login.get();
      failures.invalidate(userKey);
      return result;
    } catch (BusinessException e) {
      if (e.status == 401) {
        failures.asMap().merge(userKey, 1, Integer::sum);
        failures.asMap().merge(ipKey, 1, Integer::sum);
      }
      throw e;
    }
  }

  private int count(String key) { Integer value = failures.getIfPresent(key); return value == null ? 0 : value; }
}
