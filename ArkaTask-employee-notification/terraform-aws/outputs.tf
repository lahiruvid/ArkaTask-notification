output "public_ip" {
  description = "Elastic IP of the VM. Point the API DNS name here."
  value       = aws_eip.arkatasks.public_ip
}

output "instance_id" {
  value = aws_instance.arkatasks.id
}

output "jenkins_tunnel" {
  description = "Open Jenkins on http://127.0.0.1:8080 through SSH."
  value       = "ssh -i <private-key> -L 8080:127.0.0.1:8080 ubuntu@${aws_eip.arkatasks.public_ip}"
}
