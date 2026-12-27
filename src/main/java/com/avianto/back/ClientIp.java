package com.avianto.back;

import org.springframework.security.web.util.matcher.IpAddressMatcher;
import java.util.List;
import java.util.stream.Stream;

/**
 * IP real del visitante cuando el sitio está detrás de Cloudflare. CF-Connecting-IP solo se cree si la
 * conexión llega desde un rango de Cloudflare, así nadie puede falsificarla pegándole directo al servidor.
 * Rangos publicados en https://www.cloudflare.com/ips/.
 */
final class ClientIp {
  private static final List<IpAddressMatcher> CLOUDFLARE = Stream.of(
      "103.21.244.0/22", "103.22.200.0/22", "103.31.4.0/22", "104.16.0.0/13", "104.24.0.0/14", "108.162.192.0/18",
      "131.0.72.0/22", "141.101.64.0/18", "162.158.0.0/15", "172.64.0.0/13", "173.245.48.0/20", "188.114.96.0/20",
      "190.93.240.0/20", "197.234.240.0/22", "198.41.128.0/17", "2400:cb00::/32", "2606:4700::/32", "2803:f800::/32",
      "2405:b500::/32", "2405:8100::/32", "2a06:98c0::/29", "2c0f:f248::/32").map(IpAddressMatcher::new).toList();

  private ClientIp() {}

  static String of(String remoteAddress, String connectingIp) {
    if (connectingIp == null || connectingIp.isBlank() || !fromCloudflare(remoteAddress)) return remoteAddress;
    return connectingIp.trim();
  }

  private static boolean fromCloudflare(String address) {
    // Solo direcciones literales: el matcher resolvería un nombre por DNS.
    if (address == null || !address.matches("[0-9.]+|[0-9a-fA-F:.]*:[0-9a-fA-F:.]*")) return false;
    return CLOUDFLARE.stream().anyMatch(range -> range.matches(address));
  }
}
