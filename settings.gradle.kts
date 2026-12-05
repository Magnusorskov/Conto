rootProject.name = "conto"

include("backend")           // Spring Boot app: sync, database, REST API
include("bank")              // BankDataProvider interface and Conto's bank types (no frameworks)
include("bank-enablebanking") // Enable Banking adapter implementing BankDataProvider
