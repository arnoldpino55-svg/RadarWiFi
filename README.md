# Radar Wi-Fi

App Android personal en Kotlin (Material 3 oscuro, español, sin publicidad) diseñada para el **Samsung Galaxy S20 FE** (Android 13/14, One UI 5.1).

## Pestañas
1. **Radar:** señal en vivo en dBm (`NetworkCallback` con `FLAG_INCLUDE_LOCATION_INFO`), banda 2,4/5 GHz, canal, velocidad de enlace, pitido tipo radar opcional y guardado de mediciones por lugar con delta vs. «Pegado al router».
2. **Canales:** escáner manual de redes 2,4 / 5 GHz con aviso de throttling de Android 13 (4 escaneos cada 2 min), detección de canales DFS y recomendación de canal limpio (1/6/11 en 2,4 GHz y 36–48 en 5 GHz).
3. **Internet:** diagnóstico real de conectividad (5 sondas a `connectivitycheck.gstatic.com/generate_204` y `1.1.1.1:443`) midiendo por separado DNS, handshake TCP, handshake TLS y HTTP 204, más jitter y % de pérdidas (sin ping ICMP).
4. **Plan S20 FE:** checklist persistente paso a paso y atajos verificados a Ajustes de Android/Samsung.
