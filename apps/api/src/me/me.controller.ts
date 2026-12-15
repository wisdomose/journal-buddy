import { Controller, Get } from "@nestjs/common";
import { ApiBearerAuth, ApiOkResponse, ApiProperty, ApiTags, ApiUnauthorizedResponse } from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";

export class MeDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ format: "email" }) email!: string;
  @ApiProperty() name!: string;
  @ApiProperty() emailVerified!: boolean;
}

@ApiTags("me")
@ApiBearerAuth()
@Controller("me")
export class MeController {
  @Get()
  @ApiOkResponse({ type: MeDto })
  @ApiUnauthorizedResponse({ description: "No session, or it has ended" })
  me(@Session() session: UserSession): MeDto {
    const { id, email, name, emailVerified } = session.user;
    return { id, email, name, emailVerified };
  }
}
