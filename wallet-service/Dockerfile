FROM python:3.12-slim
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY app ./app
ENV SERVER_PORT=8085 WALLET_DB_PATH=/data/wallet.db
EXPOSE 8085
CMD ["python", "-m", "app.main"]
