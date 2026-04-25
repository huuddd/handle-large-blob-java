.PHONY: up down seed bench logs clean rebuild

up:
	docker-compose up -d --build

down:
	docker-compose down -v

seed:
	./scripts/seed.sh

bench:
	./scripts/benchmark.sh

logs:
	docker-compose logs -f app

clean:
	docker-compose down -v --rmi local
	mvn clean

rebuild:
	docker-compose down -v
	docker-compose up -d --build
