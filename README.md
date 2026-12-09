# LectorYape

App Android de uso interno que lee las notificaciones de pago de Yape, las guarda en local y las publica sin duplicados a
un servidor propio en Go (API HTTPS sobre PostgreSQL), desde donde otros sistemas las consultan.

## Documentación

- [docs/API.md](docs/API.md): cómo conectar otro sistema (por ejemplo, el sistema de ventas) a la API.
- [contracts/openapi/openapi.yaml](contracts/openapi/openapi.yaml): contrato de la API (fuente de verdad).
- [docs/ARQUITECTURA.md](docs/ARQUITECTURA.md): funcionamiento de la app y del servidor.
- [docs/releases/](docs/releases/): notas de cada release.
- [AGENTS.md](AGENTS.md): reglas de trabajo del repositorio.

## Licencia

Este proyecto se distribuye bajo la licencia **PolyForm Noncommercial 1.0.0**. Consulta [LICENSE](LICENSE) para el texto completo y [COMMERCIAL.md](COMMERCIAL.md) para información sobre licenciamiento comercial.

Esta no es una licencia de código abierto en el sentido OSI, ya que prohíbe el uso comercial sin un acuerdo previo por escrito con el autor. Para acuerdos de uso comercial, contactar desde https://dylanvillacorta.com.
