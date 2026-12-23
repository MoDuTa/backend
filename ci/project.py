"""Reviewed build inventory. These names do not authorize any ECR repository."""

REPOSITORY = "MoDuTa/backend"
PRODUCER = "Backend Build and Test"
REPOSITORY_ID = "1456322366"
CENTRAL = (
    "gateway",
    "account",
    "tenant",
    "policy",
    "notification",
    "billing",
    "payment",
    "settlement",
    "mileage",
    "statistics",
    "simulator",
    "rental-central",
)
REGIONAL = ("rental-regional", "station", "bike", "integration", "field-ops", "report", "prediction")
TARGETS = CENTRAL + REGIONAL
